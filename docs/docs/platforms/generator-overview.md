# Targets and What They Support

import SupportMatrix from './_support-matrix.md';

Cloudhopper deploys the same annotated functions to seven targets. Each target is
a **generator** (it writes handler classes, Terraform and API descriptions at
compile time) plus a **provider** (the runtime library the generated handlers
call). You pick the target with a Maven profile:

| Profile / generator ID | Target | Generator module | Provider module |
|---|---|---|---|
| `aws-terraform` | [AWS Lambda](aws.md) | `generator-aws-terraform` | `provider-aws` |
| `azure-terraform` | [Azure Functions](azure.md) | `generator-azure-terraform` | `provider-azure` |
| `gcp-terraform` | [Google Cloud Functions (2nd gen)](gcp.md) | `generator-gcp-terraform` | `provider-gcp` |
| `gcp-cloudrun` | [Google Cloud Run](gcp-cloudrun.md), public and internal services per identity | `generator-gcp-cloudrun` | `provider-springboot`, `provider-http`, `provider-gcp` |
| `springboot-http` | [Spring Boot service](springboot.md) on any server | `generator-springboot` | `provider-springboot`, `provider-http` |
| `knative` | [Knative service](knative.md) on Kubernetes (Helm chart) | `generator-knative` | `provider-springboot`, `provider-http` |
| `scaleway-terraform` | [Scaleway Serverless Containers](scaleway.md) | `generator-scaleway-terraform` | `provider-springboot`, `provider-http` |

All modules are listed in [Modules](../modules/overview.md).

---

## Support matrix

Every generator declares which annotations and attributes it supports. The
same declarations drive the build and the
compatibility tests (TCK): when you
compile for a target, the build warns about every annotation or attribute it
does not claim (see
[When a target does not support something](../guides/writing-functions.md#when-a-target-does-not-support-something)),
and the TCK certifies each target against the tests whose features it claims.
The table below is generated from these declarations on every build of this
site.

<div className="support-matrix">
  <p className="support-matrix__hint">Scroll sideways for all targets.</p>
  <SupportMatrix />
</div>

Notes on the event and trigger columns:

- `@EventTrigger` lists the event sources a target supports as rows below
  `source`; today every target supports `QUEUE` and `STORAGE`, and Spring Boot, AWS and GCP also `PUSH`
  ([push channels on Spring Boot](springboot.md#push-to-browsers), [on AWS](aws.md#push-to-browsers), [on GCP](gcp.md#push-to-browsers)). On Spring Boot it is the endpoint
  `POST /events/<function name>`, and queues can also be consumed from Kafka
  (see [Queues from Kafka](springboot.md#queues-from-kafka)). On Knative a queue is a Kafka topic; storage events have no
  generated source and are posted to `POST /events/<function name>` like on
  Spring Boot. On Scaleway a queue is a Scaleway Queue (SQS); storage events
  have no trigger there either.
- A function without a trigger can be invoked directly on AWS (Lambda
  invoke). On Azure every function also gets the HTTP route
  `/api/<function name>_http_function_trigger`, and on GCP every function has an
  HTTPS URL. On Spring Boot, Knative and Scaleway every function gets the endpoint
  `GET`/`POST /functions/<function name>`; set
  `cloudhopper.functions.direct-endpoint=false` to switch these off.
- Vendor-specific settings, such as the processor architecture on AWS, go
  through [`@Extension`](../guides/writing-functions.md#vendor-extensions) and are
  only read by the target they are meant for.

---

## What each target generates

Every target has its own page with the generated files, the Terraform variables or
Helm values, how schedules and queues are delivered, how messages are sent, and the
runtime modules it needs:

- [AWS Lambda](aws.md)
- [Azure Functions](azure.md)
- [Google Cloud Functions](gcp.md)
- [Google Cloud Run](gcp-cloudrun.md)
- [Spring Boot](springboot.md)
- [Knative](knative.md)
- [Scaleway Serverless Containers](scaleway.md)

All targets also write the same [application manifest](#application-manifest).

---

## Configuration

Functions read [configuration](../guides/writing-functions.md#configuration)
from environment variables; each target passes them its own way.

| Target | How to set values |
|---|---|
| `aws-terraform`, `gcp-terraform` | Terraform variable `cloudhopper_config`; each function gets the values of the properties it reads |
| `azure-terraform`, `scaleway-terraform` | Terraform variable `cloudhopper_config`; all functions run in one app or container and get all values |
| `gcp-cloudrun` | Terraform variable `cloudhopper_config`; the service of an identity gets the values of the properties its functions read |
| `knative` | Helm value `env` (list of `name`/`value`) |
| `springboot-http` | environment variables or system properties (`-Dreport.bucket=…`) of the process |

`cloudhopper_config` is a map from property name to value, for example in a
`.tfvars` file:

```hcl
cloudhopper_config = {
  "report.bucket" = "acme-reports-prod"
  "report.days"   = "30"
}
```

On AWS and GCP, `terraform plan` fails if a function reads a property without
`defaultValue` that neither the map nor [your own Terraform](#values-from-your-own-terraform)
sets, and names the missing properties.
Values are plain environment variables of the function: keep secrets out of
them.

### Secrets

[Secrets](../guides/writing-functions.md#secrets) are referenced, not copied:

| Target | How to reference secrets |
|---|---|
| `aws-terraform` | Terraform variable `cloudhopper_secrets`, property name to the ARN or name of a Secrets Manager secret; see [AWS](aws.md#secrets) |
| `knative` | Helm value `secrets`: property name, Kubernetes secret and key; see [Knative](knative.md#secrets) |
| `scaleway-terraform` | Terraform variable `cloudhopper_secrets`, property name to the value, passed as a secret environment variable; the value is stored in the Terraform state; see [Scaleway](scaleway.md#secrets) |
| `springboot-http` | environment variables or system properties of the process, set from the secret store of the platform |
| `azure-terraform` | Terraform variable `cloudhopper_secrets`, property name to the resource ID of a Key Vault secret; see [Azure](azure.md#secrets) |
| `gcp-terraform`, `gcp-cloudrun` | Terraform variable `cloudhopper_secrets`, property name to a Secret Manager secret; see [GCP](gcp.md#secrets) |

On Spring Boot, `@ConfigProperty` reads MicroProfile Config, not Spring's
`application.properties`; set the values as environment variables or system
properties.

### Values from your own Terraform

The generated files and your own `.tf` files form one Terraform module, and a
variable cannot refer to resources or data sources of its own module. Values that
your Terraform creates or reads, such as the client ID of a user pool created next
to the functions or a parameter read with a `data` source, go into two locals
instead. The generated files declare them empty; redefine them in an
[override file](https://developer.hashicorp.com/terraform/language/files/override),
a file named `override.tf` or `<name>_override.tf` in
`src/main/resources/deployment/<target>/`:

```hcl
# cloudhopper_override.tf
locals {
  cloudhopper_extra_config = {
    "auth.issuer"    = "https://${aws_cognito_user_pool.main.endpoint}"
    "auth.client-id" = aws_cognito_user_pool_client.main.id
  }
  cloudhopper_extra_secrets = {
    "report.api-key" = aws_secretsmanager_secret.report_key.arn
  }
}
```

- `cloudhopper_extra_config` adds values to `cloudhopper_config`,
  `cloudhopper_extra_secrets` adds references to `cloudhopper_secrets`, in the same
  format: `aws_secretsmanager_secret.<name>.arn` on AWS,
  `azurerm_key_vault_secret.<name>.resource_versionless_id` on Azure,
  `google_secret_manager_secret.<name>.secret_id` on GCP, the value on Scaleway.
- A property may be set only once in the two variables and the two locals;
  `terraform plan` fails and names the properties that are set more than once.
- Terraform creates the referenced resources before the functions that read them,
  in the same `terraform apply`.
- `cloudhopper_bucket_names` maps the names of `@Bucket` parameters to buckets
  your Terraform creates, for example
  `{ "acme-reports" = aws_s3_bucket.reports.bucket }`. The generated Terraform
  creates no bucket for these names; the functions and their permissions use
  yours. On `aws-terraform`, `gcp-terraform`, `gcp-cloudrun` and `scaleway-terraform`.
- `cloudhopper_table_names` does the same for the tables of `@Table`
  parameters, for example `{ accounts = aws_dynamodb_table.accounts.name }`.
  On `aws-terraform`, `gcp-terraform`, `gcp-cloudrun` and `scaleway-terraform` (there the names
  of tables in the database).
- `cloudhopper_keyvalue_database_endpoint` names a Serverless SQL Database of
  your own for the tables on `scaleway-terraform`.
- Knative and Spring Boot take their configuration from Helm values and the
  environment and are not affected.

## Tags

The generated functions carry tags (labels) that say which project, version
and function they belong to. Cost allocation reports can group by them, and
tools that read a deployment can recognize the same function on another
target by its ID.

| Tag | Value |
|---|---|
| `project` | the Maven property `cloudhopper.project` (in projects from the archetype `<groupId>.<artifactId>`), else the `artifactId` |
| `project-version` | the project's version |
| `framework-version` | the Cloudhopper version that generated the configuration |
| `target` | the generator ID, for example `aws-terraform` |
| `identity` | the identity given in `@Function(identity)`, empty without one |
| `function` | the function ID, the same on every target |

How each target writes them:

- `aws-terraform`: tags `cloudhopper:<name>` on every Lambda function.
- `azure-terraform`: tags `cloudhopper:<name>` on every function app. An app
  runs the functions of one identity, so instead of `function` the tag
  `cloudhopper:functions` lists their IDs, separated by spaces (at most 256
  characters).
- `gcp-terraform`: labels `cloudhopper-<name>` on every Cloud Function. Label
  values allow only lowercase letters, digits, `-` and `_`, so other characters
  become `-` (`1.11.0` becomes `1-11-0`).
- `gcp-cloudrun`: the same labels on every Cloud Run service, internal and public, with
  `cloudhopper-identity` instead of `function`; the functions of a service are
  those of its identity in the [application manifest](#application-manifest).
- `scaleway-terraform`: tags `cloudhopper:<name>=<value>` on every container,
  with one `cloudhopper:function=<ID>` tag per function of the container.
- `knative`: labels `cloudhopper.eu/<name>` on every Knative service; the IDs
  of its functions are in the annotation `cloudhopper.eu/functions`.

Project and function ID together identify a function; the function ID alone
is unique only within a project. Projects from the archetype set
`cloudhopper.project` once, when they are created, to `<groupId>.<artifactId>`;
keep the value when you rename the artifact, so that the deployed functions
keep their project. Renaming a function (`@Function(name)`) makes it a new
function on every target.

To add tags of your own, for example a cost center, set `cloudhopper_tags`
(on `gcp-terraform` and `gcp-cloudrun`: `cloudhopper_labels`); the `cloudhopper` tags take
precedence:

```hcl
cloudhopper_tags = { "cost-center" = "4711" }   # scaleway-terraform: ["cost-center=4711"]
```

On AWS, cost allocation reports show a tag only after it is activated as a
cost allocation tag in the Billing console.

## Application manifest

Every target also writes `cloudhopper-manifest.json` into the root of the
generated configuration (for example `target/deployment/aws-terraform`). It
describes the functions of the application independently of the target, for
tools that compare targets, check portability or report on a deployment:

```json
{
  "manifestVersion": 1,
  "project": "com.example.shop",
  "projectVersion": "1.4.0",
  "frameworkVersion": "1.16.0",
  "target": "aws-terraform",
  "functions": [
    {
      "id": "createorder",
      "memory": 512,
      "timeout": 30,
      "minInstances": 0,
      "maxInstances": 0,
      "identity": "orders",
      "triggers": [ { "type": "http", "method": "POST", "path": "/orders" } ],
      "bindings": {
        "tables": [ { "name": "orders", "access": "readwrite" } ],
        "buckets": [],
        "publishes": [ "order-created" ],
        "config": [ { "name": "smtp.host", "required": true } ]
      }
    }
  ]
}
```

| Field | Content |
|---|---|
| `manifestVersion` | the format version; it changes only for incompatible changes, so ignore fields you don't know |
| `project`, `projectVersion`, `frameworkVersion`, `target` | the values of the [tags](#tags) |
| `functions` | one entry per function, sorted by ID |
| `id` | the function ID, as in the `function` tag |
| `memory`, `timeout`, `minInstances`, `maxInstances` | from `@Function`, in MB, seconds and instances; `maxInstances` 0: no limit of its own |
| `identity` | `@Function(identity)`, empty without one |
| `triggers` | `http` (`method`, `path`), `schedule` (`expression`, optional `timezone`), `event` (`source`: `queue` or `storage`, `name`) |
| `bindings.tables`, `bindings.buckets` | `@Table` and `@Bucket` parameters, with `access` `read`, `write` or `readwrite` |
| `bindings.publishes` | the queues the function sends to (`@Queue`) |
| `bindings.config` | the `@ConfigProperty` names the function reads, and whether they are required |

The manifest holds the structure of the application only: no class or package
names, no configuration values, no tags of your own. It contains no timestamps
or paths of the build machine: the same code gives the same file, and the
manifests of two targets differ only in `target`.

### Upload the manifest

The goal `cloudhopper:manifest-upload` sends the manifest of a build with an
HTTP `POST` (`Content-Type: application/json`) to a URL, for a server that
collects the manifests of several projects and targets. It is not bound to a
phase; call it after the build:

```bash
mvn package -Paws-terraform cloudhopper:manifest-upload
```

The URL and an optional token come from the environment or from a server entry
in your `settings.xml`, never from the POM:

```xml
<server>
  <id>cloudhopper-manifest</id>
  <password>your-token</password>
  <configuration>
    <url>https://manifests.example.com/api/manifests</url>
  </configuration>
</server>
```

| Property | Content |
|---|---|
| `cloudhopper.manifest.url` | the URL; else the environment variable `CLOUDHOPPER_MANIFEST_URL`, else `<url>` of the server entry |
| `cloudhopper.manifest.serverId` | the server entry, `cloudhopper-manifest` by default; its password (encrypted passwords work) is the token, unless `CLOUDHOPPER_MANIFEST_TOKEN` is set |
| `cloudhopper.manifest.target` | the target whose manifest to send, if the build has several |
| `cloudhopper.manifest.file` | another manifest file |
| `cloudhopper.manifest.failOnError` | `true` fails the build when the upload fails or no URL is set; by default the goal only logs a warning |
| `cloudhopper.manifest.timeout` | connect and request timeout in seconds, 30 by default |
| `cloudhopper.manifest.skip` | skips the goal |

The token is sent as `Authorization: Bearer`, only over HTTPS (plain HTTP only to
`localhost`, for local tests), and redirects are not followed. Without a URL the
goal does nothing, so it can stay in a build that runs on machines without one.

## Behind a front proxy

A front proxy that routes requests to the functions, such as Firebase Hosting
rewrites, a load balancer, API Management or CloudFront, needs the platform name of
the function that answers a route. The names are built from `cloudhopper_name_prefix`,
the project and the identity, partly shortened with a hash, so read them from the
Terraform outputs instead of rebuilding them. Every HTTP function has the output
`<function>_function_name`:

| Target | `<function>_function_name` | Also |
|---|---|---|
| `gcp-terraform` | the Cloud Function `<prefix><function>-api` | `region` |
| `gcp-cloudrun` | the public Cloud Run service of the function's identity | `region` |
| `aws-terraform` | the Lambda function | |
| `azure-terraform` | the function `<function>_api` in the function app | `<function>_function_app_name` |
| `scaleway-terraform` | the public container of the function's identity | |

For example, a Firebase Hosting rewrite for `gcp-terraform`, generated after
`terraform apply`:

```json
{ "source": "/pingpong", "function": { "functionId": "<ping_function_name>", "region": "<region>" } }
```

The path the proxy forwards must be the path of the `@HttpTrigger`. On
`gcp-terraform`, see also [Without the API Gateway](gcp.md#without-the-api-gateway).

## CORS

A browser page on another origin may call the HTTP routes only if the responses allow its
origin (CORS). The policy is set per deployment, since the origins differ between environments;
without it, no target sends CORS headers.

```hcl
# terraform.tfvars (aws-terraform, azure-terraform, gcp-terraform, gcp-cloudrun, scaleway-terraform)
cloudhopper_cors = {
  allow_origins     = ["https://app.example.com"]  # or ["*"]
  allow_methods     = ["GET", "POST"]              # default ["*"]: any
  allow_headers     = ["Content-Type"]             # default ["*"]: any
  expose_headers    = ["Location"]                 # response headers the page may read
  max_age           = 600                          # seconds a browser may cache a preflight
  allow_credentials = false                        # cookies and Authorization
}
```

With `allow_credentials`, the origins must be listed: browsers do not send credentials to `*`.

| Target | Setting | Who answers |
|---|---|---|
| AWS | `cloudhopper_cors` | API Gateway (`cors_configuration` of the HTTP API) |
| Azure | `cloudhopper_cors` | App Service (`site_config.cors` of each function app): only the origins and `allow_credentials` apply; it allows any method and header a preflight asks for and has no setting for exposed headers or the cache time |
| GCP | `cloudhopper_cors` | the function: API Gateway passes the preflights (`OPTIONS` operations in the API config) to a function of the path |
| Scaleway | `cloudhopper_cors` | the application in the container |
| Knative | Helm value `cors` with `allowOrigins`, `allowMethods`, `allowHeaders`, `exposeHeaders`, `maxAge`, `allowCredentials` | the application |
| Spring Boot | `cloudhopper.cors.allow-origins`, `.allow-methods`, `.allow-headers`, `.expose-headers`, `.max-age`, `.allow-credentials` (or `CLOUDHOPPER_CORS_ALLOW_ORIGINS` etc.), comma separated | the application |

Where the function or application answers, a preflight does not call the function. A request
from an origin that is not allowed is still served; only the browser refuses the response to
the page.

The policy applies to all routes of a deployment. Routes that need a different policy, e.g. a
public API for any origin next to routes for one origin with credentials, go into a project of
their own, with the shared code in a library module.

## Statistics and warnings

Every instance writes a short statistics line to its log (stdout), so that you
can see how a function uses its resources without paying for custom metrics.
The first line comes after the first invocation of an instance, so that a cold
start is never lost; after that at most one line per function and window
(60 seconds by default):

```
CLOUDHOPPER-STATS v=1 fn=com.example.shop/createorder window=60 n=40 cpu=2400 idle=150 handler=8000 cold=0 rss=180
```

| Field | Content |
|---|---|
| `fn` | project and function ID, as in the [tags](#tags) |
| `window` | the length of the window, in seconds |
| `n` | invocations in the window |
| `cpu` | CPU time of the process while invocations of the function ran, in ms, all threads including garbage collection |
| `idle` | CPU time of the process between invocations in the window, in ms (JIT compilation, garbage collection, background threads) |
| `handler` | the summed wall-clock time of the invocations, in ms |
| `cold` | cold starts in the window |
| `init` | with a cold start: the time from the start of the process (or the restore of a SnapStart snapshot) to the first invocation, in ms |
| `rss` | the peak resident memory of the process, in MB |
| `fns` | only if several functions ran in the instance in this window: their number |

- `cpu` against `handler` shows how much of its time a function computes
  rather than waits. The CPU time has a resolution of 10 ms, so single
  invocations say little; sums over many invocations are accurate.
- Platforms give a function only part of a CPU at small memory sizes; a
  function that computes then shows `cpu` well below `handler`.
- `idle` is close to 0 on Lambda, which freezes an instance between
  invocations. Where the instance keeps running (Cloud Run, Azure, Knative,
  Scaleway, Spring Boot), it is the work the JVM does in the background; it
  costs CPU but belongs to no invocation.
- Where invocations of several functions overlap in one instance (Azure,
  Knative, Scaleway, Spring Boot), the CPU time of the overlap is split between
  them by the number of their running invocations; `idle` is split by handler
  time, and `fns` says how many functions shared the instance.
- Values a platform does not provide are left out. The line contains no
  request data and no configuration values.

An instance also warns once per condition:

- `CLOUDHOPPER-WARN ... memory`: its peak memory exceeded 90 % of its memory
  limit (the function's memory size, or the container's memory limit).
- `CLOUDHOPPER-WARN ... cpu throttled`: the container reports CPU throttling
  (cgroup `cpu.stat`), where the platform exposes it.

The lines are written after an invocation, never in the background, and cost
nothing measurable. To turn them off, or to change the window:

| Target | Off | Window |
|---|---|---|
| Terraform targets | `cloudhopper_stats = false` | `cloudhopper_stats_window = 300` |
| Knative | Helm value `stats: false` | Helm value `statsWindow: 300` |
| Spring Boot | `CLOUDHOPPER_STATS=off` or `-Dcloudhopper.stats=off` | `CLOUDHOPPER_STATS_WINDOW` or `-Dcloudhopper.stats.window` |

To observe invocations yourself, implement
`eu.cloudhopper.mc.runtime.spi.InvocationObserver` and register it with
`ServiceLoader` (`META-INF/services`); the providers call it around every
invocation. Its method `window(WindowStatistics)` receives the values of each
line, also when the line is turned off.

### CloudWatch metrics (AWS)

For dashboards and alarms, or to watch a function for a while, the AWS target can
send the same values as CloudWatch metrics. List the functions and the time until
which their metrics are sent in `cloudhopper_metrics`:

```hcl
cloudhopper_metrics = {
  createorder = "2026-12-07T00:00Z" # until then
  pricelist   = ""                  # without an end
}
```

This sets `CLOUDHOPPER_METRICS=cloudwatch` and `CLOUDHOPPER_METRICS_UNTIL` in
the environment of these functions only, and allows the role of their identity
`cloudwatch:PutMetricData` in the namespace `Cloudhopper` (other functions with the
same identity get the permission too, but send nothing). Sending is part of
`eu.cloudhopper.mc:provider-aws`, the runtime of every `aws-terraform` project.

The metrics are in the namespace `Cloudhopper`, with one dimension
`Function=<project>/<function ID>`, one value per window:

| Metric | Unit | Statistic to use |
|---|---|---|
| `Invocations` | Count | Sum |
| `HandlerTime` | Milliseconds | Sum |
| `CpuTime` | Milliseconds | Sum; `CpuTime / HandlerTime` is the share of time the function computes |
| `MemoryPeak` | Megabytes | Maximum |
| `ColdStarts` | Count | Sum; sent only for windows with a cold start |

On the JVM, the invocation that ends a window sends it (one request per window and
instance, typically 10 to 30 ms); the native runtime sends after the response,
before the next invocation. A failure is logged once and never fails the function.
After `CLOUDHOPPER_METRICS_UNTIL`, nothing is sent; remove the entry with the next
deployment.

CloudWatch charges per metric and month, prorated by the hour: a function sends four
to five metrics, so watching it for a day costs a few cents, watching 100 functions
for a month about as much as 500 custom metrics. Changing the environment in the
console or CLI works too and takes effect with the next instance, but the next
`terraform apply` resets it.

## Terraform and provider versions

The generated Terraform requires Terraform `>= 1.5.0, < 2.0.0` (`required_version`)
and is tested with Terraform 1.17.

Terraform allows only one `required_providers` block per directory. The provider
versions therefore belong in your own `main.tf`, next to the provider configuration.
The exception is Scaleway, where the generated files declare the provider. Projects
created with the [archetype](../modules/maven-archetype.md) already contain these
constraints:

| Target | Provider constraints in `main.tf` |
|---|---|
| `aws-terraform` | `hashicorp/aws ~> 6.0` |
| `azure-terraform` | `hashicorp/azurerm ~> 4.0` |
| `gcp-terraform` | `hashicorp/google ~> 8.0`, `hashicorp/google-beta ~> 8.0`, `hashicorp/local ~> 2.0` |
| `gcp-cloudrun` | `hashicorp/google ~> 8.0`, `hashicorp/random ~> 3.0` |
| `scaleway-terraform` | none: the generated files declare `scaleway/scaleway ~> 2.92`. Do not add a `required_providers` block to your `main.tf` |

Without a constraint, `terraform init` installs the latest major version of the
provider, which the generated files may not support. Older projects should add the
block, for example on AWS:

```hcl
terraform {
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}
```

---

## Maven configuration

Projects created with the [archetype](../modules/maven-archetype.md) have a
profile per target, so building for a target is
`mvn clean install -P<generator ID>`. All targets build into the same `target`
directory, and `clean` deletes it: `mvn clean install -Paws-terraform` removes the
jar a previous `-Pspringboot-http` build left there. To keep the artifacts of
several targets, build them one after the other without `clean`, or copy each
target's artifacts away before building the next. Each profile adds the generator (in
`provided` scope: only the annotation processor uses it) and the provider (the
runtime of the generated handlers), and passes the generator ID to the annotation
processor:

```xml
<compilerArgs>
    <arg>-AgeneratorId=${generator.id}</arg>
    <arg>-AconfigOutputDir=${project.build.directory}/deployment/${generator.id}</arg>
    <arg>-AartifactId=${project.artifactId}</arg>
    <arg>-Aversion=${project.version}</arg>
    <arg>-Aproject=${cloudhopper.project}</arg>
    <arg>-Aclassifier=${jar.classifier}</arg>
    <arg>-AtargetDir=${project.build.directory}</arg>
</compilerArgs>
```

---

## See also

- [Native images](../guides/native-images.md): the recommended build for AWS Lambda, Spring Boot, Knative and Scaleway
- [Customizing targets](../guides/customizing-targets.md): override templates or add a target of your own
- [Modules](../modules/overview.md): all published modules and what they contain
