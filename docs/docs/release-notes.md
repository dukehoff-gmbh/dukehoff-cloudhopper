---
id: release-notes
title: Release notes
---

# Release notes

What changed in each release. Releases are published on Maven Central and
announced on [GitHub](https://github.com/dukehoff-gmbh/dukehoff-cloudhopper/releases),
together with the full list of changes. What is being worked on is tracked in the
[issues](https://github.com/dukehoff-gmbh/dukehoff-cloudhopper/issues).

## Unreleased

**Before upgrading**, check this change:

- `gcp-terraform`: an HTTP function without a schedule or event trigger is deployed only as
  `<function>-api`. The next `terraform apply` deletes its Cloud Function `<function>`, which only
  direct calls reached; `<function>_direct_url` and the other outputs of the
  function now describe `<function>-api`. This halves the Cloud Functions, builds and
  `minInstances` instances of such functions. See
  [One or two Cloud Functions](platforms/gcp.md#one-or-two-cloud-functions)

New:

- `gcp-terraform`: the variable `cloudhopper_api_gateway = false` creates no API Gateway, for
  projects whose front proxy (e.g. Firebase Hosting rewrites) calls the public `<function>-api`
  functions directly; `<function>_url` is then the function's URL. See
  [Without the API Gateway](platforms/gcp.md#without-the-api-gateway). With the default `true`,
  `terraform plan` shows the gateway's resources moved to index `[0]`, without changes
- Every HTTP function has the Terraform output `<function>_function_name`, the platform name
  of what answers its route (Cloud Function, Cloud Run service, Lambda function, Azure function,
  Scaleway container), for front proxies; `gcp-terraform` also outputs `region`, and
  `azure-terraform` `<function>_function_app_name`. See
  [Behind a front proxy](platforms/generator-overview.md#behind-a-front-proxy)
- `@Function(maxInstances)`, the most instances of a function, the cap on its cost under load;
  by default `0`, no limit of its own. The Terraform variable `cloudhopper_max_instances` is the
  default for the other functions: on `gcp-terraform` `max_instance_count`, on `aws-terraform`
  the reserved concurrency, on `gcp-cloudrun` a service gets the smallest of its functions
  (the variable existed there), on `azure-terraform` `app_scale_limit` of each function app.
  The manifest has `maxInstances` next to `minInstances`. See
  [Writing functions](guides/writing-functions.md)
- `gcp-terraform`: concurrent requests per instance with the variables `cloudhopper_concurrency`
  (default `1`, as before) and `cloudhopper_concurrency_by_function`; above 1 a function gets at
  least one vCPU. See [Concurrent requests](platforms/gcp.md#concurrent-requests)
- `@QueryParam(defaultValue)` and `@HeaderParam(defaultValue)`: the value of an absent parameter,
  checked against the parameter's type at build time. A present but empty parameter stays the
  empty string (400 for numbers and booleans). See
  [Binding request data](guides/writing-functions.md#binding-request-data)

## 1.16

**Before upgrading**, check these changes:

- `scaleway-terraform`, **breaking** for deployments with `privacy = "public"`: the
  endpoints the platform calls (`/events/`, `/schedules/`, `/functions/`) run in private
  containers. An identity with HTTP routes gets a second container
  `<name>[-<identity>]-internal`; one without routes keeps its container, now private.
  Direct calls need an IAM API key with `ContainersPrivateAccess` in `X-Auth-Token`
  (output `internal_urls`)
- `gcp-terraform`, **breaking**: the bucket of the function archives is named
  `<prefix><project_name>-<environment>-functions-<GCP project ID>`, since bucket names
  are global. The next `terraform apply` replaces the bucket and uploads the archive
  again; to keep the old name, set `function_bucket_name` to
  `<prefix><project_name>-<environment>-functions`
- `@HttpTrigger`, **breaking** for projects with two routes of the same operation ID:
  they now fail the build on every target. Without `operationId`, the operation gets the
  function's name in lower case
- `gcp-terraform` and `azure-terraform`: the name of the archive object (GCP) or blob
  (Azure) contains the MD5 of its content. The next `terraform apply` replaces it once
  and deploys the functions again

New:

- Target **`gcp-cloudrun`**: the Spring Boot application on
  [Google Cloud Run](platforms/gcp-cloudrun.md), a public service for the HTTP routes and
  an internal one for the other endpoints per identity, also as a native image. The
  variable `cloudhopper_cpu_idle` allocates the CPU only during requests, billed per
  request; see [Sizing the services](platforms/gcp-cloudrun.md#sizing-the-services)
- Push to browsers on `aws-terraform`: an API Gateway WebSocket API, a connection
  function and a DynamoDB table hold the connections. See
  [AWS](platforms/aws.md#push-to-browsers)
- Generated Dockerfile (JVM): with a memory limit on the container, the heap starts at
  half of it and grows to three quarters instead of the JVM's default quarter, which
  left small containers collecting garbage constantly. `JAVA_OPTS` adds options to
  `java`; see [JVM heap in the container](platforms/springboot.md#jvm-heap-in-the-container)

Fixed:

- `gcp-terraform`: the `<function>-api` functions behind the API Gateway answered 403 in
  a new project, through the gateway, directly and through Firebase Hosting rewrites.
  They get `roles/run.invoker` for `allUsers` on their Cloud Run service instead of
  `roles/cloudfunctions.invoker` on the function; the next `terraform apply` replaces
  the binding
- `gcp-terraform`: with two or more `@HttpTrigger` without `operationId`, API Gateway
  refused the API at `terraform apply` ("Cannot convert to service config"); the
  operations had an empty ID
- `gcp-terraform` and `azure-terraform`: a rebuilt archive with an unchanged version
  (e.g. `1.0-SNAPSHOT`) was not deployed
- `HandlerContext.getMemoryLimitInMB()` on the Spring Boot based targets (Spring Boot,
  Knative, Scaleway, Cloud Run) returned a fixed 256; it is the memory of the container,
  from `CLOUDHOPPER_MEMORY_MB` or the cgroup limit, `-1` if neither is known
- Authenticated routes fetch the issuer's keys while the function instance starts, not
  on the first request. On AWS Lambda with 128 MB the first request could time out
  fetching them; the connect timeout to the issuer is 10 s instead of 5 s

## 1.15

**Before upgrading**, check these changes:

- Modules, **breaking**: the feature modules are merged into one provider module
  per cloud. Remove dependencies on `provider-aws-publisher`,
  `provider-aws-blobstore`, `provider-aws-keyvalue`, `provider-aws-metrics`,
  `provider-azure-publisher`, `provider-azure-blobstore`,
  `provider-azure-keyvalue`, `provider-gcp-publisher`, `provider-gcp-blobstore`
  and `provider-gcp-keyvalue`; `provider-aws`, `provider-azure` and
  `provider-gcp` contain them. Package names are unchanged. `knative` and
  `scaleway-terraform` projects replace `provider-aws-blobstore` and
  `provider-aws-publisher` (and their exclusions) by the new module
  `provider-s3-sqs`, the S3 and SQS clients without AWS Lambda
- AWS, Azure, GCP, **breaking**: an HTTP body of type `String` is the text as it
  was sent, as on Spring Boot; before, it was parsed as a JSON string
  (`"\"abc\""` gave `abc`). See [The body as it was sent](guides/writing-functions.md#the-body-as-it-was-sent)
- GCP, **breaking**: bodies, replies and queue messages are read and written
  with Jackson instead of Gson, as on the other targets. Classes need getters
  (or public fields) to be written and a default constructor with setters, or
  must be records, to be read; `null` values are written instead of left out
- HTTP parameters, **breaking**: a boolean path, query or header parameter
  accepts only `true` and `false`, in any case; other values answer 400 instead
  of reaching the function as `false`. Invalid numbers answer 400 instead of
  500. A missing `int`, `long`, `double` or `boolean` parameter answers 400
  once the handlers are generated again
- API, **breaking**: `HandlerContext` no longer has `getInvokedFunctionArn()`,
  `getLogGroupName()` and `getLogStreamName()`, which were deprecated. On AWS
  the environment variables `AWS_LAMBDA_LOG_GROUP_NAME` and
  `AWS_LAMBDA_LOG_STREAM_NAME` hold the log group and stream
- GCP: functions get at least 256 MB, also with the default
  `@Function(memory = 128)`; with 128 MB the JVM exceeded the limit while
  starting and the first request failed with 503. The build notes which
  functions get more than declared. See [Memory](platforms/gcp.md#memory)
- AWS: an unexpected error is logged as `Function failed:` instead of
  `Handler error:`; adjust log filters and alerts that match the old text
- Smoke report: with `cloudhopper.smoke.requireAll` the build also fails when
  the manifest has no functions or no test passed, and only passed tests count:
  functions called only by aborted tests or outside a test method are
  `not tested`. See [The report](guides/smoke-tests.md#the-report)

New:

- Push to browsers on `springboot-http` and `gcp-terraform`: a function hands
  out tickets with `@Push` channels, sends messages to topics, and functions with
  `@EventTrigger(source = PUSH)` learn of connects and disconnects. On Google
  Cloud a gateway on Cloud Run holds the WebSocket connections; its image is
  `ghcr.io/dukehoff-gmbh/cloudhopper-push-gateway:1.15.0`. See
  [Pushing to browsers](guides/writing-functions.md#pushing-to-browsers),
  [Spring Boot](platforms/springboot.md#push-to-browsers) and
  [Google Cloud](platforms/gcp.md#push-to-browsers). The other targets follow
- HTTP bodies of type `byte[]` get the request body byte for byte, on every
  target, e.g. to check a webhook's signature. On Azure, binary content arrives
  decoded as UTF-8
- Spring Boot: `cloudhopper.auth.emulator=true` accepts the unsigned tokens of
  the Firebase Auth emulator when `FIREBASE_AUTH_EMULATOR_HOST` is set, for
  local tests; see [Authentication](guides/writing-functions.md#authentication)
- An `HttpStatusException` with a 5xx status and a cause is logged once with its
  stack trace; the response never contains the cause. 4xx answers are not logged
- Smoke report: `schemaVersion`, `requireAll`, the GitHub Actions run, and the
  number of passed and aborted tests; the summary lists the untested functions
  in a section of their own. A JSON schema and example reports describe the
  format; see [Format](guides/smoke-tests.md#format)
- Guides: [Migrating Firebase Callable Functions](guides/migrating-firebase-callable.md),
  Firebase Authentication as token provider, and changing the port of the
  Spring Boot application

Fixed:

- GCP: HTTP requests longer than 15 seconds answered 504 from the API Gateway;
  it now waits as long as the function's timeout, at most 600 seconds. See
  [Long HTTP requests](platforms/gcp.md#long-http-requests)
- GCP: request bodies and events lost their line breaks
- Spring Boot native images and Spring AOT: `cloudhopper.publisher`,
  `cloudhopper.events.broker`, `cloudhopper.schedules.in-process`,
  `cloudhopper.schedules.endpoint` and `cloudhopper.functions.direct-endpoint`
  kept their build-time values; they are read at runtime now, and the Kafka
  publisher works in native images
- AWS, Azure: a request body or queue message with a property the input type
  does not have was rejected with 400; unknown properties are ignored, as on the
  other targets

## 1.14

**Before upgrading**, check these changes to existing deployments:

- Azure, **breaking**: the function apps are named
  `<cloudhopper_name_prefix><project_name>-<environment>[-<identity>]` instead of
  `my-shared-function-app[-<identity>]`, since app names are global and two
  deployments collided. The next apply creates new function apps with new
  hostnames; update clients and DNS that use the old ones
- AWS: the HTTP API no longer sends `Access-Control-Allow-Origin: *`. Without
  `cloudhopper_cors` there are no CORS headers; set it to allow browser pages on
  other origins (see [CORS](platforms/generator-overview.md#cors))
- Azure: the functions reach their storage with the managed identity of their
  function app, so the deployer needs the right to assign roles (e.g. Role Based
  Access Control Administrator, limited to the storage data roles); new or changed
  role assignments can take a few minutes to apply. Poison queues that the
  Functions host already created must be imported with `terraform import` before
  the next apply. The Functions host moves to a new storage account; the data
  stays where it is (see [Storage and permissions](platforms/azure.md#storage-and-permissions))
- AWS: the first apply creates a new deployment of the HTTP API (without
  downtime) and uploads the artifact one last time (see the fixes below)

New:

- `cloudhopper_cors` (Helm: `cors`) sets a CORS policy on all HTTP targets; see
  [CORS](platforms/generator-overview.md#cors)
- `cloudhopper_name_prefix` on Azure, GCP and Scaleway, as on AWS, so several
  environments can share one account, subscription or project; see the guide
  [Multiple environments](guides/multiple-environments.md)
- AWS: `@Function(minInstances)` is applied as provisioned concurrency on a
  published version (alias `live`); together with SnapStart it is a build error;
  see [Minimum instances](platforms/aws.md#minimum-instances)
- Azure: one managed identity per function app, with roles on exactly the
  containers, tables and queues its functions use
- Smoke tests: the build generates a typed client with one method per function,
  the new module `cloudhopper-smoke` runs JUnit tests with
  `@CloudhopperSmokeTest` against a deployment, and `cloudhopper:smoke-report`
  lists every function as passed, failed or not tested; the archetype has the
  profile `smoke`; see [Smoke tests](guides/smoke-tests.md)
- Exit test template: the archetype option `exitTest=true` adds a GitHub workflow
  that deploys the project to Knative on kind and runs its smoke tests; see
  [Exit test in CI](guides/exit-test.md)
- `cloudhopper:manifest-upload` sends the application manifest to a URL, with a
  token from `settings.xml` or the environment; see
  [Upload the manifest](platforms/generator-overview.md#upload-the-manifest)
- AWS: the new module `provider-aws-metrics` sends the statistics of the
  functions listed in `cloudhopper_metrics` to CloudWatch, optionally until a
  given time; see [CloudWatch metrics (AWS)](platforms/generator-overview.md#cloudwatch-metrics-aws)
- The statistics line has the new field `idle`: the CPU time between
  invocations, which `cpu` no longer includes

Fixed:

- Archetype: in projects generated with the profile `deploy-with-terraform`
  (1.13.0), Terraform ran in a directory of the machine that built the archetype
  and with its `PATH`. Projects generated with 1.13.0 can replace the
  `<workingDirectory>` of the executions `terraform-init` and `terraform-command`
  with `${project.build.directory}/deployment/${generator.id}` and their `<PATH>`
  with `${path.extras}:${env.PATH}`
- AWS: setting, changing or removing `cloudhopper_cors` takes effect with the
  next apply; before, the stage kept serving the previous deployment
- AWS: the artifact no longer shows a change in every plan and is no longer
  uploaded on every apply when S3 stored it in parts
- When only some classes of a module were compiled (an IDE's compile-on-save,
  non-incremental builds), the manifest, the shared Terraform and the smoke client
  contained only their functions

## 1.13

- Every target writes `cloudhopper-manifest.json` next to the generated
  configuration: a machine-readable description of the functions with their
  memory, timeout, triggers, bindings and identity, without class names; see
  [Application manifest](platforms/generator-overview.md#application-manifest)
- Each instance writes a `CLOUDHOPPER-STATS` line to stdout once per window
  (60 seconds by default) with invocations, CPU time, handler time and cold
  starts, and a `CLOUDHOPPER-WARN` line when memory comes close to the limit or
  the CPU is throttled. On by default on all targets; `cloudhopper_stats` and
  `cloudhopper_stats_window` (Helm: `stats`, `statsWindow`) switch it off or
  change the window; see
  [Statistics and warnings](platforms/generator-overview.md#statistics-and-warnings)
- SPI `InvocationObserver` for code of your own that wants to be told about
  each invocation

## 1.12

- The generated functions carry tags (labels) with project, version, target,
  identity and function ID on all targets, for cost allocation and for tools
  that recognize a function across targets; `cloudhopper_tags` adds tags of
  your own; see [Tags](platforms/generator-overview.md#tags)
- `HandlerContext` is the same on every target: `getProject()`,
  `getFunctionId()`, `getTarget()`, `getRegion()` and `isColdStart()`. The
  AWS-only `getInvokedFunctionArn()`, `getLogGroupName()` and
  `getLogStreamName()` are deprecated; see
  [HandlerContext](modules/deployment-config-api.md#handlercontext)
- The project ID in the tags and in `getProject()` is the Maven property
  `cloudhopper.project`, else the `artifactId`; new projects from the archetype
  set it to `<groupId>.<artifactId>`. To set it in an existing project, add
  `<arg>-Aproject=${cloudhopper.project}</arg>` to the compiler arguments
- Two functions of a project with the same `@Function` name (compared without
  case) are a build error
- Docs: [Services without a portable API](guides/platform-specific-services.md),
  with email as the example: an interface of your own, one implementation per
  target, selected by the target's Maven profile

## 1.11

- AWS: the new `cloudhopper-maven-plugin` builds the native image
  (`cloudhopper:native-image`) and runs it locally before a deployment
  (`cloudhopper:native-smoke`): every function's handler starts in the Lambda
  base image and runs its request path, so missing reflection metadata fails
  the build instead of the deployed function; events of your own run the
  functions themselves. The archetype's `aws-native` profile uses both goals;
  see [Native image](platforms/aws.md#native-image)
- AWS: a value `ssm:<parameter name>` in `cloudhopper_config` is read from SSM
  Parameter Store when Terraform plans, e.g. the issuer and client ID of a
  Cognito user pool; see
  [Configuration from SSM Parameter Store](platforms/aws.md#configuration-from-ssm-parameter-store)
- Docs: logs on AWS, and an SLF4J binding for libraries such as the AWS SDK;
  see [Logs](platforms/aws.md#logs)

## 1.10

- Identities on Azure, Knative and Scaleway: every `@Function(identity)` gets a
  deployment unit of its own, a function app with its own managed identity, a
  Knative service with its own service account, a container; the functions
  without an identity share the default unit. All units run the same package,
  and each answers only for the functions of its identity. Existing deployments
  keep their app or container as the default unit; see
  [Identities and permissions](guides/writing-functions.md#identities-and-permissions)
- Native image: types the application reads or writes as JSON itself are marked
  with `@Reflective` and registered with the types they contain; array types are
  always registered. Missing metadata now answers 500 with the generic body, and
  the log names the type; see [Native image](platforms/aws.md#native-image)
- Authentication: `cloudhopper.auth.required-claims` lists claims every token
  must have, e.g. `token_use=access` to refuse Amazon Cognito ID tokens
- AWS: `@OnPrime` methods of a function class warm its own dependencies before
  the SnapStart snapshot; see [SnapStart](platforms/aws.md#snapstart)
- AWS, GCP, Azure: the generated Terraform refers to the artifact relative to
  the module instead of the absolute path of the build machine;
  `cloudhopper_artifact_dir` sets another directory
- AWS: switching SnapStart or the runtime replaces the invoke permissions
  without a gap in which requests fail
- Archetype: switching between the JVM and the native profile regenerates the
  deployment without `mvn clean`
- Azure: the package blob uses `storage_container_id` instead of the deprecated
  `storage_account_name`; with an old `.terraform.lock.hcl`, run
  `terraform init -upgrade`

## 1.9

- Spring Boot, Knative and Scaleway: the application can run as a GraalVM native
  image with the profile `springboot-native`; the generated Dockerfile compiles
  it in its first stage. It starts in under 100 ms instead of over a second and
  needs about a fifth of the memory. The annotation processor generates the
  reflection configuration for the functions' types; see
  [Native image](platforms/springboot.md#native-image)
- Tables on Knative and Scaleway (PostgreSQL) work in a native image
- AWS: functions with SnapStart prime their request path before the snapshot,
  without running the function; the first request after a restore takes about
  380 ms instead of 1.4 s, the cold start about 840 ms instead of 1.9 s; see
  [SnapStart](platforms/aws.md#snapstart)

## 1.8

- Authentication: a route that only signed-in users of an OpenID Connect provider
  may call declares `@HttpTrigger(authenticated = true)`, optionally with
  `scopes`. The generated handler verifies the bearer token (signature, issuer,
  audience, expiry) on every target and answers 401 or 403; the function reads
  the caller's claims with `@ClaimParam` or a `Claims` parameter. The provider is
  configured with `cloudhopper.auth.issuer` and `cloudhopper.auth.audience`; see
  [Authentication](guides/writing-functions.md#authentication)
- AWS: API Gateway checks the tokens of authenticated routes as well, with a JWT
  authorizer, so refused requests do not invoke the function
- AWS: the functions can run as a GraalVM native image on the custom runtime
  (`provided.al2023`) with the profile `aws-native`: cold starts of about 140 ms
  instead of over a second, and about a third of the memory. The annotation
  processor generates the reflection configuration for the functions' types;
  see [Native image](platforms/aws.md#native-image)
- AWS and GCP: a project without HTTP functions no longer generates an API;
  on AWS such a project failed to generate
- GCP: the API Gateway copy of a function gets the function's configuration
  and secrets; before, functions behind API Gateway that read
  `@ConfigProperty` values failed

## 1.7

- HTTP functions set their status and headers: return `HttpResponse<T>`
  (e.g. 201 with `Location`, 204, `Cache-Control`, or a `text/csv` body sent as
  it is), or throw `HttpStatusException` for statuses 400 to 599, answered with
  `{"error": "<message>"}`; see [Responses](guides/writing-functions.md#responses)
- All targets answer errors the same way: any other exception answers 500 with
  `{"error": "Internal Server Error"}` and is logged; before, AWS and Azure sent
  the exception's message to the client
- A request body that is not valid JSON for the function's input type answers
  400 instead of 500
- Azure: an empty body of a `POST`, `PUT` or `PATCH` request is passed as no
  input instead of failing

## 1.6.1

- HTTP functions with `@PathParam`, `@QueryParam`, `@HeaderParam` or `@RequestBody`
  parameters no longer get the warning that the annotation is not supported by
  the generator (an error with `-Acloudhopper.strictFeatureCheck=true`); the
  parameters were always passed through. The warning was wrong since 1.4.0

## 1.6

- Buckets: a function reads and writes objects through a `BlobStore` parameter
  annotated with `@Bucket`, declaring `READ`, `WRITE` or `READ_WRITE` access: S3 on
  AWS, Cloud Storage on GCP, Blob Storage on Azure, Object Storage on Scaleway,
  S3-compatible storage on Knative, and directories (or S3) on Spring Boot. The
  generator creates the buckets unless they are `existing`, and on AWS and GCP
  gives each identity exactly the declared permissions; see
  [Reading and writing buckets](guides/writing-functions.md#reading-and-writing-buckets)
- Tables: a function reads and writes items of a key-value table (partition and
  sort key, typed attributes, prefix queries, conditional updates) through a
  `KeyValueStore` parameter annotated with `@Table`: DynamoDB on AWS, Firestore
  on GCP, Table Storage on Azure, PostgreSQL on Knative (through JDBC) and on
  Scaleway (a Serverless SQL Database), in memory or PostgreSQL on Spring Boot.
  Reads are strongly consistent on every target; see
  [Reading and writing tables](guides/writing-functions.md#reading-and-writing-tables)
  and the Tables section of each [platform](platforms/generator-overview.md)
- Tables on GCP need the Firestore API and the Cloud Resource Manager API; on
  Scaleway the container connects as an IAM application with the permission set
  `ServerlessSQLDatabaseReadWrite`, passed in the variable
  `cloudhopper_keyvalue_credentials`; see
  [Scaleway](platforms/scaleway.md#tables)

## 1.5.1

- AWS: functions with [SnapStart](platforms/aws.md#snapstart) read secrets and send
  messages with `@Queue`; before, they failed with "No AWS credentials in the
  environment", because Lambda passes the credentials of SnapStart functions through
  the container credentials endpoint instead of environment variables

## 1.5

- Secrets: a property read with `@ConfigProperty` can reference a secret in the
  target's secret store instead of a value, with the Terraform variable
  `cloudhopper_secrets`: Secrets Manager on AWS, Key Vault on Azure, Secret
  Manager on GCP; on Knative a Kubernetes secret, on Scaleway a secret
  environment variable. A function's identity may read exactly the secrets its
  functions read; see [Secrets](guides/writing-functions.md#secrets)
- Values from your own Terraform, such as the ID of a resource created next to
  the functions, go into the locals `cloudhopper_extra_config` and
  `cloudhopper_extra_secrets` in an override file; see
  [Values from your own Terraform](platforms/generator-overview.md#values-from-your-own-terraform)
- GCP: every identity becomes a service account of its own, with
  `roles/pubsub.publisher` on exactly the topics its functions send to; see
  [Identities and permissions](platforms/gcp.md#identities-and-permissions)
- Coding agents: projects created with the archetype contain an `AGENTS.md` and
  the Agent Skill `cloudhopper`; existing projects can add the skill, and the
  documentation is listed in `/llms.txt`; see
  [Coding agents](modules/maven-archetype.md#coding-agents)
- Azure: routes match literal path segments regardless of case, so functions
  with upper-case letters in their name receive their path parameters

### Upgrading from 1.4

- **GCP:** the functions no longer run as the default compute service account.
  Grant what a function needs beyond its triggers and topics to the service
  account of its identity. Deploying needs `roles/iam.serviceAccountAdmin`,
  `roles/iam.serviceAccountUser` and `roles/pubsub.admin`; see
  [GCP](platforms/gcp.md#identities-and-permissions)

## 1.4

- `@Queue`: functions send messages to queues with a `Publisher<T>` parameter, on
  every target: SQS on AWS and Scaleway, Pub/Sub on GCP, Storage queues on
  Azure, Kafka on Knative and Spring Boot. The runtime modules use small HTTP
  clients of their own instead of the cloud SDKs; see
  [Sending messages](guides/writing-functions.md#sending-messages)
- Configuration with MicroProfile Config: `@ConfigProperty` on a parameter or
  `ConfigProvider.getConfig()`, with the values per deployment in the Terraform
  variable `cloudhopper_config`; see
  [Configuration](guides/writing-functions.md#configuration)
- AWS: SnapStart with the vendor extension `x-aws-snapstart`; see
  [SnapStart](platforms/aws.md#snapstart)
- AWS: a direct invocation of a function passes its input to the function

## 1.3.1

- `@Function(identity)`: on AWS every function runs as an execution role of its
  own, or functions share one by declaring the same identity. A role has logging
  and the permissions of its functions' triggers; the read access to all buckets
  of the account is gone. See
  [Identities and permissions](guides/writing-functions.md#identities-and-permissions)
- Numbers of 1000 and above, such as `memory = 1024`, are generated without a
  thousands separator; with 1.3.0 they depended on the build machine's locale

## 1.3

- Spring Boot 4.1 for the targets `springboot-http`, `knative` and
  `scaleway-terraform`
- Smaller function jars: the generator is a build-time dependency, and the
  function only needs the API and a small runtime library per cloud
  (`provider-aws`, `provider-azure`, `provider-gcp`). The AWS runtime no longer
  uses the AWS SDK v1
- AWS: the API is served on the `$default` stage, Terraform manages the log
  groups with a retention (`log_retention_days`), and new variables for the
  stage and the artifact bucket
- The generated Terraform declares the Terraform versions it supports; the
  archetype adds provider version constraints to `main.tf`
- Projects created with the archetype deploy without changes
- Generated handlers support parameterized types and methods that declare
  checked exceptions
- Request data is no longer written to the function log

### Upgrading from 1.2

- **Dependencies:** add the generator in `provided` scope and the runtime
  library of the cloud, e.g. `provider-aws`; see the
  [AWS generator](platforms/aws.md#runtime-modules)
- **Spring Boot targets:** the application needs Spring Boot 4: replace
  `spring-boot-starter-web` with `spring-boot-starter-webmvc`, and for Kafka add
  `spring-boot-starter-kafka`; see
  [Spring Boot](platforms/springboot.md)
- **AWS:** URLs no longer contain `/test`; set `api_stage_name = "test"` to keep
  them. Import the existing log groups once before the next `apply`; see
  [AWS](platforms/aws.md)
- **Terraform:** add provider version constraints to your `main.tf`; see
  [Terraform and provider versions](platforms/generator-overview.md#terraform-and-provider-versions)

## 1.2

- New target `knative`: a Helm chart for any Kubernetes cluster with Knative
  Serving and Eventing; schedules as `PingSource`, queues from Kafka with a
  dead-letter topic
- New target `scaleway-terraform`: Scaleway Serverless Containers via
  Terraform; cron triggers and Scaleway Queues with a dead-letter queue
- Both new targets run the Spring Boot application and are certified by the TCK
- GCP applies `@Function(minInstances)`
- The TCK now checks every attribute a target claims; claims without an
  implementation were removed, so the build warns about them
- Targets can claim single values of an attribute, such as
  `@EventTrigger(source = QUEUE)`; the support matrix shows them

## 1.1

- `@EventTrigger` for queues and storage buckets on all four targets, with
  `EventMetadata` and at-least-once delivery
- Spring Boot: executable jar from the archetype, a direct endpoint
  `/functions/<function name>` for every function, `@ScheduledTrigger`
  (in-process and `POST /schedules/<function name>`), queues from Kafka
- The Spring Boot target is certified by the TCK like the cloud targets
- Generated [support matrix](platforms/generator-overview.md#support-matrix) and
  build warnings for anything a target ignores
- [API reference](pathname:///api/index.html) (Javadoc) on this site

## 1.0

- First release on Maven Central: `@Function`, `@HttpTrigger` and
  `@ScheduledTrigger` with deployments generated for AWS, Azure and GCP
  (Terraform) and Spring Boot, and the Maven archetype
- Use 1.0.1: in 1.0.0 the archetype generates broken `springboot-http` and
  `azure-terraform` profiles
