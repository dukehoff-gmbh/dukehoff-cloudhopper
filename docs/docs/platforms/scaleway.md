---
title: Scaleway Serverless Containers
sidebar_label: Scaleway
---

# Scaleway Serverless Containers

The `scaleway-terraform` generator builds on `springboot-http`: it generates the
same Spring Boot application and adds Terraform under
`target/deployment/scaleway-terraform` that runs it as one Scaleway Serverless
Container. The account setup and the deployment are described in the
[Scaleway setup guide](../setup/scaleway-prerequisites.md).

## What is generated

| Template | Output | Purpose |
|---|---|---|
| `container.ftl` | `container.tf` | Container namespace `<cloudhopper_name_prefix><container_name>` and container; variables for the image, scaling, memory, CPU, timeout, privacy, environment and the queues; starts the application with `cloudhopper.schedules.in-process=false` |
| `cronTrigger.ftl` | `<function>_schedule_cronTrigger.tf` | Cron trigger with `schedule` and `timezone` that calls `POST /schedules/<function name>` |
| `queueTrigger.ftl` | `<function>_event_queueTrigger.tf` | For a queue: the queue `<cloudhopper_name_prefix><queue>`, the dead-letter queue `<cloudhopper_name_prefix><queue>-dlq` and a trigger that delivers to `POST /events/<function name>` |
| `sqs.ftl` | `sqs.tf` | Activates Scaleway Queues in the project and creates the credentials of the queues and triggers; written once for all event functions |
| `publisher.ftl` | `publisher.tf` | For `@Queue` publishers: credentials that may only publish, and the queue URLs and credentials as environment of the container |
| `buckets.ftl` | `buckets.tf` | For `@Bucket` parameters: an Object Storage bucket per name, the variable `cloudhopper_blobstore_credentials`, and the endpoint, bucket names and key as environment of the container |
| `tables.ftl` | `tables.tf` | For `@Table` parameters: a Serverless SQL Database, the variable `cloudhopper_keyvalue_credentials`, and the JDBC URL, table names and database user as environment of the container |

The container pulls the image given in the variable `image`. Build it from the
generated Dockerfile for `linux/amd64` and push it to a registry first; the
profile builds the executable jar `<artifactId>-<version>-scaleway-terraform.jar`
that the Dockerfile packages.

## Schedules and queues

Schedules and queues reach the container through Scaleway triggers, so they work
while the container is scaled to zero:

- **Schedules:** the cron trigger fires once per schedule, independent of the
  number of instances, and evaluates `timezone`.
- **Queues:** the trigger calls the function with the message as the body. When
  the function fails, the trigger calls it again, up to four times 30 seconds
  apart, and then returns the message to the queue. After
  `queue_max_receive_count` receives (default 1) the message moves to the
  dead-letter queue. The trigger sends no message ID and no attempt count, so
  `EventMetadata` stays empty and the attempt is always 0.

## Sending messages

A [`@Queue`](../guides/writing-functions.md#sending-messages) publisher sends to
the Scaleway Queue of the consuming function through the SQS API of Scaleway
Queues, with the SQS client of `eu.cloudhopper.mc:provider-s3-sqs`; the
archetype adds it. The generated `publisher.tf`
creates credentials that may only publish and passes them, the region and the
queue URLs to the container. The SQS limits apply: at most 256 KiB per message
and 10 messages per batch. Queues outside the project (`existing = true`) are not
supported yet.

## Buckets

A [`@Bucket`](../guides/writing-functions.md#reading-and-writing-buckets) store
reads and writes Scaleway Object Storage through its S3 API, with the S3 client of
`eu.cloudhopper.mc:provider-s3-sqs`. The generated `buckets.tf` creates a bucket
`<cloudhopper_name_prefix><name>` in the region of the container, unless the name
is `existing` or mapped in `cloudhopper_bucket_names`, and passes the endpoint
`https://s3.<region>.scw.cloud` and the bucket names to the container.

The container signs its requests with an IAM API key, which the generated
Terraform does not create. Pass it in the variable
`cloudhopper_blobstore_credentials`; `terraform plan` fails without it when a
function has a `@Bucket` parameter:

```hcl
cloudhopper_blobstore_credentials = {
  access_key = "SCW..."
  secret_key = "..."
}
```

The key belongs to an IAM application with the permission set
`ObjectStorageReadOnly` or `ObjectStorageFullAccess` in the project. These
permissions cover every bucket of the project, and all functions run in one
container with one key: the runtime checks the declared `access` of each
parameter, Scaleway only the key's permissions. Like `cloudhopper_secrets`, the
key is stored in the Terraform state.

## Tables

A [`@Table`](../guides/writing-functions.md#reading-and-writing-tables) store
keeps its items in a table of a Scaleway Serverless SQL Database (PostgreSQL),
through JDBC with `eu.cloudhopper.mc:provider-jdbc-keyvalue`, which the archetype
adds. The generated `tables.tf` creates one database
`<cloudhopper_name_prefix><container_name>-tables` in the region of the container
for all tables, unless the local `cloudhopper_keyvalue_database_endpoint` names
the endpoint of a database of your own. The database scales to zero when idle.
The application creates each table it uses on first access, named like the
`@Table` parameter unless it is mapped in `cloudhopper_table_names`; an
`existing` table must already be there. Destroying the deployment deletes the
database and its items.

The container connects as an IAM application, which the generated Terraform does
not create. Pass its ID and the secret key of one of its API keys in the variable
`cloudhopper_keyvalue_credentials`; `terraform plan` fails without it when a
function has a `@Table` parameter:

```hcl
cloudhopper_keyvalue_credentials = {
  principal_id = "<IAM application ID>"
  secret_key   = "..."
}
```

The application needs the permission set `ServerlessSQLDatabaseReadWrite` in the
project, which also allows it to create the tables. As with buckets, all
functions share this user: the runtime checks the declared `access` of each
parameter. The secret key is stored in the Terraform state.

## Secrets

The Terraform variable `cloudhopper_secrets` maps a property name to the value of a
[secret](../guides/writing-functions.md#secrets):

```hcl
cloudhopper_secrets = {
  "report.api-key" = "..."
}
```

The container gets each value as a secret environment variable of the property
(`report.api-key` → `REPORT_API_KEY`). Scaleway Serverless Containers cannot
reference Scaleway Secret Manager, so the values are passed to Terraform and are
**stored in the Terraform state**: keep the state in a protected backend, and pass
the values through `TF_VAR_cloudhopper_secrets` or a `.tfvars` file that is not
committed. `terraform plan` fails if a property is set in both
`cloudhopper_config` and `cloudhopper_secrets`.

## Resources and scaling

`@Function` settings for memory, timeout and instances are not claimed: all
functions run in one container, so these are set for the whole container with
the variables `memory_limit_bytes`, `cpu_limit`, `timeout`, `min_scale` and
`max_scale`.

The JVM image sizes its heap from `memory_limit_bytes`
([JVM heap in the container](springboot.md#jvm-heap-in-the-container)). For CPU-heavy
functions, startup and memory, see
[Sizing the services](gcp-cloudrun.md#sizing-the-services) on Cloud Run, which runs the
same application.

## Identities

Every identity (`@Function(identity = "...")`) gets a container of its own,
`<container_name>-<identity>`; the functions without an identity run in `container_name`.
All containers run the same image, and each answers only the endpoints of the functions of
its identity (`CLOUDHOPPER_IDENTITY`); the cron and queue triggers call the container of the
function's identity. The outputs `urls` and `container_ids` map each identity to its
container (`""` for the default one).

## Public routes and private endpoints

Scaleway sets the privacy per container, not per path. So that the endpoints the platform
calls (`POST /events/<function>`, `POST /schedules/<function>` and the direct calls
`/functions/<function>`) are never public, an identity with HTTP routes gets two containers
from the same image when `privacy` is `public` (the default):

- `<container_name>[-<identity>]`, public, serves only the HTTP routes
  (`CLOUDHOPPER_ENDPOINTS=public`); the other endpoints answer 404 there.
- `<container_name>[-<identity>]-internal`, private, serves only the other endpoints
  (`CLOUDHOPPER_ENDPOINTS=internal`); the cron and queue triggers call it.

An identity without HTTP routes has only its one container, private. With `privacy = "private"`
every identity has one private container for everything. A private container answers only
requests with the secret key of an IAM API key whose policy grants `ContainersPrivateAccess` in
the project, in the header `X-Auth-Token`; the triggers need none. The output `internal_urls`
maps each identity to its private container. An identity named `internal`, or
`<identity>-internal` next to `<identity>`, would collide with these names and is refused at
plan time.

Scaleway allows container names of up to 34 characters; a longer name keeps its start and
gets six characters of a hash of the full name, for the private container before `-internal`.

The two containers of an identity scale and start independently: with `min_scale = 0` each
has its own cold starts.

The credentials of the object storage, the database
and the queues (`cloudhopper_*_credentials`) are those of the project and are passed to all
containers.

## Native image

The service can run the application as a GraalVM native image, which starts in well under a
second instead of several seconds on a cold request: build with
`-Pscaleway-terraform,springboot-native`, and the generated Dockerfile compiles the native image; see
[Spring Boot: Native image](springboot.md#native-image). Scaleway runs `linux/amd64` containers: build the native image on an x86 machine (or in CI), since an emulated build takes very long.

## Runtime modules

The archetype adds these dependencies to the profile; add them yourself in a project of your own:

| Dependency | Scope | Contains |
|---|---|---|
| `eu.cloudhopper.mc:generator-scaleway-terraform` | `provided`: only the annotation processor uses it | Templates and template registration; builds on `generator-springboot` |
| `eu.cloudhopper.mc:provider-springboot` | compile | The Spring Boot runtime, see [Spring Boot](springboot.md#runtime-modules) |
| `eu.cloudhopper.mc:provider-http` | compile | `HandlerContext` for HTTP services |
| `org.springframework.boot:spring-boot-starter-webmvc` | compile | Spring MVC |
| `eu.cloudhopper.mc:provider-s3-sqs` | compile | `@Queue` publishers for the SQS API of Scaleway Queues, `@Bucket` stores for the S3 API of Scaleway Object Storage |
| `eu.cloudhopper.mc:provider-jdbc-keyvalue` | compile | `@Table` stores for PostgreSQL, with the PostgreSQL JDBC driver and HikariCP |
