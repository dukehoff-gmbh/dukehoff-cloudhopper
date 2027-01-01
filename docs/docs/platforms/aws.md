---
title: AWS Lambda
sidebar_label: AWS Lambda
---

# AWS Lambda

The profile `aws-terraform` deploys every function as an AWS Lambda function, with
Terraform for the infrastructure: API Gateway (HTTP API) for HTTP triggers,
EventBridge for schedules, SQS and S3 for events. Set up the account and the tools
with the [AWS setup guide](../setup/aws-prerequisites.md).

## What is generated

| Template | Output | Purpose |
|---|---|---|
| `handler.ftl` | Java | Lambda handler classes; `Auto` routes API Gateway, SQS, S3, schedule and direct calls |
| `shared.ftl` | Terraform | Artifact bucket |
| `identity.ftl` | Terraform | Execution role per identity |
| `function.ftl` | Terraform | Lambda function |
| `integration.ftl` | Terraform | API Gateway integration and permission per HTTP function |
| `api.ftl` | Terraform | HTTP API with its OpenAPI description |
| `schedule.ftl` | Terraform | EventBridge rule |
| `queue.ftl` | Terraform | SQS queue and event source mapping |
| `storage.ftl` | Terraform | S3 bucket and event notification |
| `push.ftl` | Terraform | WebSocket API, connection function, table and key of the [push channels](#push-to-browsers) |
| `pushevent.ftl` | Terraform | The invocation target of an `@EventTrigger(source = PUSH)` function |

## Logs

What a function writes with `java.util.logging` or to standard output goes to the log group
`/aws/lambda/<function name>`, which the generated Terraform creates with the retention
`log_retention_days`. Cloudhopper's own runtime logs with `java.util.logging` and needs no
logging library.

Libraries that log through SLF4J, such as the AWS SDK for Java v2, need a binding; without one,
every cold start prints `SLF4J: Failed to load class "org.slf4j.impl.StaticLoggerBinder"` and
their messages are lost. Cloudhopper does not choose one for you. To send them to the same
output as the function's, add the binding to `java.util.logging`:

```xml
<dependency>
    <groupId>org.slf4j</groupId>
    <artifactId>slf4j-jdk14</artifactId>
    <version>2.0.17</version>
</dependency>
```

It brings `slf4j-api` 2, which also serves libraries built against SLF4J 1.7 (the SDK brings
1.7.36), and works in a [native image](#native-image). To drop the libraries' messages instead,
use `org.slf4j:slf4j-nop`; for structured JSON logs, a binding of your logging library.

## Running a scheduled function by hand

A `@ScheduledTrigger` function can be invoked directly, e.g. after a deployment or to try a new
build. It accepts an EventBridge scheduled event, and an empty object as well; both run it
without input:

```bash
aws lambda invoke --function-name <prefix><function> --payload '{}' \
  --cli-binary-format raw-in-base64-out response.json
```

With [SnapStart](#snapstart) or [minimum instances](#minimum-instances), add `--qualifier live` to run the published version.

## Terraform variables

The generated Terraform has these variables for the deployment as a whole; set them
in a `.tfvars` file or with `-var`:

| Variable | Default | Effect |
|---|---|---|
| `api_stage_name` | `$default` | API Gateway stage. `$default` serves the API without a stage segment (`https://<api>.execute-api.<region>.amazonaws.com/players`); any other name becomes the first path segment. On `$default`, API Gateway answers `/ping` and `/sping` with its own health check; a function on one of these paths makes `terraform plan` fail with a hint, so set a stage name or change the path |
| `log_retention_days` | `30` | Retention of the log groups `/aws/lambda/<function>`, which Terraform creates before the functions |
| `artifact_bucket_force_destroy` | `false` | Lets `terraform destroy` delete the artifact bucket even if it contains objects Terraform does not manage |
| `cloudhopper_name_prefix` | empty | Prefix for all resource names, e.g. for several deployments in one account |

## SnapStart

Java functions start slowly on a new instance: the JVM starts and the function is
initialized on the first request. With Lambda SnapStart, Lambda initializes a published
version once, takes a snapshot of the initialized environment, and starts new instances
from that snapshot:

```java
@Function(name = "hello", extensions = @Extension(
        name = ExtensionKeys.Aws.SnapStart.KEY,
        value = ExtensionKeys.Aws.SnapStart.Values.PUBLISHED_VERSIONS))
```

For such a function, every `terraform apply` that changes it publishes a new version, and the
alias `live` points to it. API Gateway, EventBridge schedules, SQS and S3 invoke the
alias; invoking the function without a qualifier runs `$LATEST` without SnapStart.

Until Lambda has taken the snapshot, a new version is `Pending` and cannot be invoked.
The generated Terraform therefore waits with `aws lambda wait published-version-active`
before it moves the alias, so the triggers keep invoking the previous version during the
deployment. This needs the [AWS CLI v2](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)
on the machine running Terraform, with the same credentials as Terraform, and it
adds the time of the snapshot (usually under a minute) to the deployment.

Before the snapshot, the generated handler primes itself: it runs the path of a request once
without calling the function (the conversion of an API Gateway event, Jackson for the function's
body type, the responses of a result, an error and an invalid body), so that restored instances
do not load and compile it on their first request. In a measurement (arm64, 512 MB, an HTTP
function with a JSON body) the first request after a restore took about 380 ms instead of 1.4 s,
and the cold start about 840 ms instead of 1.9 s. The function's own code is not run before the
snapshot, so it has no effects on tables, queues or buckets. To warm clients or caches of your
own, annotate a method of the function class with `@OnPrime`; it is called before the snapshot:

```java
public class Prices {
    private final PriceList prices = new PriceList();

    @OnPrime
    void prime() {
        prices.load();   // e.g. read the price list from a bucket once
    }

    @Function(name = "price", extensions = @Extension(name = ExtensionKeys.Aws.SnapStart.KEY,
            value = ExtensionKeys.Aws.SnapStart.Values.PUBLISHED_VERSIONS))
    public Price price(@PathParam String sku) { ... }
}
```

The method has no parameters and is not private; an exception is logged and does not stop the
snapshot. Without SnapStart, it is not called. For the shortest cold
starts, see [Native image](#native-image).

All instances restored from one snapshot share the state created during initialization:
create random values, unique IDs and network connections in the function call, not in
constructors or static initializers, or renew them in a `org.crac` `afterRestore` hook.

Terraform does not delete old versions; they count toward Lambda's code storage quota per
region. SnapStart cannot be combined with provisioned concurrency, see
[Minimum instances](#minimum-instances).

## Minimum instances

`@Function(minInstances = n)` becomes provisioned concurrency: Lambda keeps `n` instances of
the function initialized, so that requests up to that concurrency do not wait for a cold start.

```java
@Function(name = "checkout", minInstances = 1)
```

As with SnapStart, every `terraform apply` that changes the function publishes a new version,
the alias `live` points to it, and API Gateway, EventBridge schedules, SQS and S3 invoke the
alias. The provisioned concurrency is configured on the alias. Lambda initializes the
instances when the alias moves to a new version, which adds a few minutes to a deployment;
until they are ready, requests are served by on-demand instances.

Provisioned concurrency is billed per instance and hour while it is configured, also without
requests, in addition to the requests themselves. The account's concurrency limit must leave at
least 100 unreserved executions besides it.

Lambda does not combine provisioned concurrency with SnapStart on one version, so a function
with both fails the build; a [native image](#native-image) has no SnapStart and can use
`minInstances`.

## Maximum instances

`@Function(maxInstances = n)` becomes the reserved concurrency of the function: at most `n`
executions run at the same time, further requests are throttled (API Gateway answers `429`,
SQS and EventBridge retry). Functions without it get `cloudhopper_max_instances`, by default
`null`: unreserved, limited only by the account.

```java
@Function(name = "checkout", minInstances = 1, maxInstances = 20)
```

Reserved concurrency is taken from the account's concurrency limit, which must keep at least
100 unreserved executions, so the sum of all reservations in the region has to fit. With
`minInstances`, the provisioned concurrency must not exceed it; the build checks this for
`@Function`, and `terraform apply` fails if `cloudhopper_max_instances` is less than a
function's `minInstances`. The output `<function>_reserved_concurrency` is the value, `-1`
when unreserved.

## Native image

The functions can also run as a GraalVM native image on the Lambda custom runtime
(`provided.al2023`) instead of the Java runtime. A native image starts in a fraction of the
time and needs about a third of the memory: for a function with a JSON body, a cold start took
about 140 ms instead of 1.2–1.8 s on the Java runtime (512–1024 MB) and about 840 ms with
SnapStart.

Build with the profile `aws-native` in addition to `aws-terraform`:

```bash
mvn package -Paws-terraform,aws-native
```

- The profile runs the goal `cloudhopper:native-image` of the `cloudhopper-maven-plugin`: it
  builds the executable `bootstrap` with GraalVM in a container, so it needs Docker (native
  images cannot be cross-compiled), and packs it into
  `target/<artifactId>-<version>-aws-terraform-native.zip`. The build takes about a minute and
  a few GB of memory; `-Dnative.options=-J-Xmx3g` limits it, `-Dnative.image=...` selects
  another GraalVM image.
- `mvn verify -Paws-terraform,aws-native` also runs `cloudhopper:native-smoke`: it starts the
  `bootstrap` locally in the Lambda base image `public.ecr.aws/lambda/provided:al2023`, once per
  function, and runs the request path of each (as the SnapStart priming does, without the
  function's code, so it needs no cloud access). Errors that exist only in a native image, such
  as missing reflection metadata, fail the build there instead of after the deployment. To run
  functions themselves, list events in `src/test/native-smoke/events.json`:

  ```json
  [
    {"function": "price", "event": {"customer": "acme"}, "environment": {"PRICE_LIST": "test"}}
  ]
  ```

  An event fails the build when the invocation fails or an HTTP function answers 5xx;
  `-Dnative.smoke.function=<name>` runs one function, `-Dnative.smoke.skip` skips the goal.
- The generated Terraform deploys that zip with `runtime = "provided.al2023"`. One executable
  serves all functions; `eu.cloudhopper.mc.provider.aws.NativeRuntime` creates the handler the
  function's handler setting names.
- The executable is built for `arm64` (Graviton) by default, and all functions run on that
  architecture. For x86 set `-Dnative.architecture=x86_64`; building for an architecture other
  than the machine's runs emulated and is much slower. A function whose
  `ExtensionKeys.Aws.Architecture` extension asks for another architecture does not compile.
- SnapStart is only available for the Java runtime: the extension is ignored for a native image
  (with a warning).
- Jackson binds the functions' body, result and queue message types reflectively. The annotation
  processor generates the reflection configuration for these types and the types they contain
  (`META-INF/native-image/cloudhopper/<function>/reachability-metadata.json`), with their
  array types.
- Types the application reads or writes as JSON itself, e.g. records it stores in a table or
  returns inside a `Map`, are marked with `@Reflective`; the types they contain come along:

  ```java
  @Reflective
  public record Measurement(String detected, List<Day> days) { }
  ```

  `@Reflective(types = {...})` registers types of a library the same way. Each type gets a file
  of its own (`META-INF/native-image/cloudhopper/types/<type>/`). As an escape hatch,
  `-AnativeReflectionPackages=<package>` (archetype property `native.reflection.packages`)
  registers the classes of a package themselves, without the types they refer to.
- Missing metadata fails with an `Error` (`MissingReflectionRegistrationError`), not an
  exception: the function answers 500, and the log names the type.
- Code of your own that uses reflection, dynamic proxies or resources needs
  [reachability metadata](https://www.graalvm.org/latest/reference-manual/native-image/metadata/)
  of its own; libraries often bring it, or the
  [tracing agent](https://www.graalvm.org/latest/reference-manual/native-image/metadata/AutomaticMetadataCollection/)
  records it.

## Sending messages

A function with a [`@Queue`](../guides/writing-functions.md#sending-messages)
parameter needs the dependency `eu.cloudhopper.mc:provider-aws`; the
archetype adds it. It sends through the SQS API, signed with the credentials of
the function's execution role, without the AWS SDK. The generated Terraform passes
the queue URL as the environment variable `CLOUDHOPPER_QUEUE_<NAME>_URL` and grants
the function's identity `sqs:SendMessage` on exactly that queue.

## Push to browsers

For the [push channels](../guides/writing-functions.md#pushing-to-browsers) of a
project, the generated Terraform (`push.tf`) adds an API Gateway WebSocket API,
a function that manages the connections, a DynamoDB table and a key:

- **Tickets** point to the WebSocket API:
  `wss://<api>.execute-api.<region>.amazonaws.com/push?channel=<channel>&token=…`.
  One API serves all channels of the project. The key that signs the tickets is a
  secret in Secrets Manager with 32 random bytes; the identities of the functions
  with `@Push` may read it.
- **Connect and disconnect** go to the function `<prefix><project_name>-push`. It
  runs `PushConnectionHandler` of `provider-aws` from the project's own artifact,
  with SnapStart on the Java runtime and as the native image with
  `-Aruntime=native`. On connect it checks the ticket: API Gateway refuses a
  connection with an invalid or expired ticket before anything is stored. It keeps
  the connections and their topics in the table `<prefix><project_name>-push` and
  invokes the `@EventTrigger(source = PUSH)` functions of the channel
  asynchronously; Lambda retries a failed invocation twice. API Gateway reports a
  disconnect on a best effort basis: if it misses one, the connection's entries
  expire after 2 hours and no DISCONNECTED event is sent.
- **`send`** reads the connections of the topic from the table and posts the
  message to each of them through the API Gateway Management API
  (`PostToConnection`), up to 32 at a time. The identities of the functions with
  `@Push` may do so (`execute-api:ManageConnections`). A connection that is gone
  is removed from the table. A message can have at most 128 KB; `send` throws
  `PushException` for a larger one, and when API Gateway refuses the messages for
  missing permissions.
- **Limits of API Gateway.** A connection lasts at most 2 hours and is closed
  when it has been idle for 10 minutes. The browser keeps it
  open by sending a short message now and then, as the
  [example](../guides/writing-functions.md#pushing-to-browsers) does; these
  messages are answered by API Gateway itself and invoke no function. After the
  2 hours the browser connects again.
- **Costs.** API Gateway bills messages and connection minutes, DynamoDB the
  reads and writes on demand, Lambda the connects and disconnects. There is no
  instance that runs while idle.
- Pages of any origin can connect: the ticket authorizes the connection, not the
  origin.
- The SnapStart version of the connection function needs the AWS CLI during
  `terraform apply`, as for [SnapStart](#snapstart) functions.

## Buckets

A function with a [`@Bucket`](../guides/writing-functions.md#reading-and-writing-buckets)
parameter needs the dependency `eu.cloudhopper.mc:provider-aws`; the
archetype adds it. It calls the S3 REST API, signed with the credentials of the
function's execution role, without the AWS SDK. The generated Terraform

- creates the S3 bucket `<cloudhopper_name_prefix><name>`, unless a storage
  trigger of the project already creates it, the parameter is `existing`, or the
  local `cloudhopper_bucket_names` names a bucket of your own;
- passes the bucket's name as the environment variable
  `CLOUDHOPPER_BUCKET_<NAME>_NAME` and outputs it as `bucket_<name>`;
- grants the function's identity `s3:ListBucket` and `s3:GetObject` for `READ`,
  `s3:PutObject` and `s3:DeleteObject` for `WRITE`, on exactly this bucket.

## Tables

A function with a [`@Table`](../guides/writing-functions.md#reading-and-writing-tables)
parameter needs the dependency `eu.cloudhopper.mc:provider-aws`; the
archetype adds it. It calls the DynamoDB API, signed with the credentials of the
function's execution role, without the AWS SDK, and reads with
`ConsistentRead`. The generated `api_tables.tf`

- creates the DynamoDB table `<cloudhopper_name_prefix><name>` (on demand, the
  string partition key `_pk` and the string sort key `_sk`), unless the parameter
  is `existing` or the local `cloudhopper_table_names` names a table of your own,
  which needs the same keys;
- passes the table's name as the environment variable
  `CLOUDHOPPER_TABLE_<NAME>_NAME` and outputs it as `table_<name>`;
- grants the function's identity `dynamodb:GetItem` and `dynamodb:Query` for
  `READ`, `dynamodb:PutItem`, `dynamodb:UpdateItem`, `dynamodb:DeleteItem` and
  `dynamodb:BatchWriteItem` for `WRITE`, on exactly this table.

Destroying the deployment deletes the tables it created, with their items.

## Configuration from SSM Parameter Store

A value of `cloudhopper_config` can refer to a parameter of SSM Parameter Store, e.g. one that
another Terraform stack writes:

```hcl
cloudhopper_config = {
  "cloudhopper.auth.issuer"   = "ssm:/app/auth/issuer"
  "cloudhopper.auth.audience" = "ssm:/app/auth/client-id"
}
```

Terraform reads the parameter when it plans (`data "aws_ssm_parameter"`), so the value is also
known where the generated Terraform itself needs it, e.g. for the API Gateway JWT authorizer, and
the functions get it like any other value; a changed parameter takes effect with the next
`terraform apply`. The deployment needs `ssm:GetParameter`. Only `String` and `StringList`
parameters: a `SecureString` would end up in plain text in the functions' environment and the
state, so the plan refuses it; pass secrets in `cloudhopper_secrets`. References are resolved in
`cloudhopper_config`; in `cloudhopper_extra_config`, refer to a data source of your own Terraform.

## Secrets

The Terraform variable `cloudhopper_secrets` maps a property name to a secret in
AWS Secrets Manager, by ARN or by name:

```hcl
cloudhopper_secrets = {
  "prices.gcp-credentials" = "arn:aws:secretsmanager:eu-central-1:123456789012:secret:gcp-credentials-AbCdEf"
  "report.api-key"         = "report-api-key"
}
```

- A function gets the references of the properties it reads in the environment
  variable `CLOUDHOPPER_SECRETS`. On first access, `provider-aws` reads the value
  with `GetSecretValue`, signed with the credentials of the execution role,
  without the AWS SDK. The value stays in memory for the life of the instance.
  A binary secret is read as UTF-8.
- The role of the function's identity gets `secretsmanager:GetSecretValue` on
  exactly these secrets (policy `<function>-secrets`). A secret given by name
  matches any ARN of that name with the random suffix that Secrets Manager
  appends. A secret encrypted with a customer managed KMS key also needs
  `kms:Decrypt` on that key; attach it to `aws_iam_role.identity_<identity>`.
- `terraform plan` fails if a property is set in both `cloudhopper_config` and
  `cloudhopper_secrets`. A property without `defaultValue` must be in one of the
  two maps.
- Create the secrets yourself, in your own Terraform or outside it; the generated
  Terraform only references them.

A non-secret parameter, e.g. from the SSM Parameter Store, needs no runtime lookup:
pass its value through `cloudhopper_config`, for example read in the deployment
pipeline and set as `TF_VAR_cloudhopper_config` or in a `.tfvars` file.

## Identities and permissions

Every [identity](../guides/writing-functions.md#identities-and-permissions) becomes an
IAM role named `<cloudhopper_name_prefix><project_name>-<identity>`, the execution role
of its functions. The role has `AWSLambdaBasicExecutionRole` for logging and, for
queue-triggered functions, the permissions to receive and delete the queue's messages.
Storage triggers need no permission on the role: S3 invokes the function through a
resource-based permission.

Attach further permissions in your own `.tf` file next to `main.tf`, to the role
`aws_iam_role.identity_<identity>`:

```hcl
resource "aws_iam_role_policy" "connector_assume_reader" {
  role = aws_iam_role.identity_connector.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "sts:AssumeRole"
      Resource = "arn:aws:iam::*:role/ReaderRole"
    }]
  })
}
```

The outputs `identity_<identity>_role_name` and `identity_<identity>_role_arn` give the
role's name and ARN, e.g. for a trust policy in another account. The name stays the same
as long as the identity does. IAM limits it to 64 characters; a longer name makes
`terraform plan` fail with a hint to shorten `project_name`, the prefix or the identity.

:::note Upgrading from 1.3.0 or earlier
All functions used to share the role `<project_name>-lambda-execution-role`, which also
had `AmazonS3ReadOnlyAccess` (read access to every bucket in the account). Terraform
replaces it with one role per identity. Permissions you attached to
`aws_iam_role.lambda_exec` now belong to the role of the identity that needs them, and a
function that read buckets through `AmazonS3ReadOnlyAccess` needs an explicit policy.
:::

:::note Upgrading from 1.2 or earlier
- The stage used to be named `test`, so URLs contained `/test`. To keep these URLs, set `api_stage_name = "test"`.
- The log groups already exist, because Lambda created them on the first invocation. `terraform apply` then fails with *already exists*. Import each group once, then apply again:

  ```bash
  terraform import 'aws_cloudwatch_log_group.<function id>_logs' /aws/lambda/<function name>
  ```

  Alternatively, delete the groups; this also deletes the logs they contain.
:::

## Runtime modules

The archetype adds these dependencies to the profile; add them yourself in a project of your own:

| Dependency | Scope | Contains |
|---|---|---|
| `eu.cloudhopper.mc:generator-aws-terraform` | `provided`: only the annotation processor uses it | Templates and template registration |
| `eu.cloudhopper.mc:provider-aws` | compile | `NativeRuntime`, the entry point of a [native image](#native-image); base classes of the generated handlers: `ApiGatewayEventRouter` (the Lambda entry point `<Handler>$Auto::handleRequest`, which routes API Gateway, SQS, S3, schedule and direct calls), `SqsEventHandler` (reports failed messages as batch item failures), `S3EventHandler`, the `ConfigSource` that reads secrets from Secrets Manager, `@Table` stores for DynamoDB and the [statistics as CloudWatch metrics](generator-overview.md#cloudwatch-metrics-aws) for the functions in `cloudhopper_metrics`; all without the AWS SDK |
| `eu.cloudhopper.mc:provider-s3-sqs` | compile, through `provider-aws` | `@Queue` publishers for SQS, `@Bucket` stores for S3, `SigV4Signer`/`AwsCredentials` for the AWS APIs the runtime calls itself; without the AWS SDK |
| `eu.cloudhopper.mc:cloudhopper-maven-plugin` | build plugin | the goals `native-image` and `native-smoke` (profile `aws-native`); `smoke-report` for the [smoke tests](../guides/smoke-tests.md) |
