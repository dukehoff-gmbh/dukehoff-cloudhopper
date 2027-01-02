---
title: Google Cloud Functions
sidebar_label: Google Cloud Functions
---

# Google Cloud Functions

The profile `gcp-terraform` deploys every function as a Cloud Function (2nd gen),
with Terraform for the infrastructure: API Gateway for HTTP triggers, Cloud
Scheduler for schedules, Pub/Sub and Cloud Storage with Eventarc for events. Set up
the project and the tools with the
[Google Cloud setup guide](../setup/gcp-prerequisites.md). To run the functions on
Cloud Run instead, with services per identity and also as a native image, see
[Google Cloud Run](gcp-cloudrun.md).

## What is generated

| Template | Output | Purpose |
|---|---|---|
| `handler.ftl` | Java | `HttpFunction` per function; also receives Pub/Sub and Cloud Storage events |
| `apiIntegrationClass.ftl` | Java | Subclass that knows the route pattern of an `@HttpTrigger`, for path parameters |
| `shared.ftl` | Terraform | Source bucket and archive; the archive's object name contains the MD5 of its content, so that a rebuilt archive is deployed also with an unchanged version |
| `function.ftl` | Terraform | Cloud Function and invoker permission for functions with a schedule, an event trigger or no trigger; see [One or two Cloud Functions](#one-or-two-cloud-functions) |
| `apiIntegration.ftl` | JSON | OpenAPI operation per HTTP function; the backend `deadline` is the function's `@Function(timeout)`, at most 600 seconds |
| `apiRegistration.ftl` | Terraform | Separate Cloud Function `<name>_api` behind the API Gateway, public (`roles/run.invoker` for `allUsers` on its Cloud Run service) |
| `api.ftl` | Terraform | API Gateway API, config and gateway built from the operations; none with `cloudhopper_api_gateway = false`, see [Without the API Gateway](#without-the-api-gateway) |
| `schedule.ftl` | Terraform | Cloud Scheduler job |
| `queue.ftl` | Terraform | Pub/Sub topic and Eventarc trigger |
| `storage.ftl` | Terraform | Cloud Storage bucket and Eventarc trigger |
| `push.ftl` | Terraform | `push.tf`: the [push gateway](#push-to-browsers) on Cloud Run, its key and permissions, for projects with `@Push` |

## Memory

A function gets at least 256 MB on GCP, also with the default
`@Function(memory = 128)`. With 128 MB, the JVM of a Java function exceeds the
limit when an instance starts: Cloud Run ends the instance, and the request that
started it fails with `503 Service Unavailable`. The build notes which functions
get more than declared; declare `@Function(memory = 256)` or more to make it
explicit.

## Instances

`@Function(minInstances)` and `@Function(maxInstances)` set `min_instance_count` and
`max_instance_count` of the function's Cloud Functions. The maximum is
the cap on the cost under load: beyond it, requests wait briefly for a free instance
and are then refused with `429`. Functions without `maxInstances` get
`cloudhopper_max_instances`, by default `null`: the Cloud Functions default. The
outputs `<function>_min_instance_count` and `<function>_max_instance_count` are the
values Cloud Functions stores.

## Concurrent requests

An instance of a Cloud Function serves one request at a time by default. Functions that
mostly wait for databases or other services need far fewer instances, and fewer cold
starts, when an instance serves several requests at once:

```hcl
cloudhopper_concurrency             = 1
cloudhopper_concurrency_by_function = { search = 40, getplayer = 20 }
```

- `cloudhopper_concurrency` (default `1`) applies to every function;
  `cloudhopper_concurrency_by_function` sets single functions, keyed by the function ID
  (the `@Function` name in lower case). It is deployment configuration, not an
  annotation: the right value depends on the memory and the load, which differ between
  environments.
- Both set `max_instance_request_concurrency` of the function's Cloud Functions. Above 1
  a function with less than 2048 MB gets `available_cpu = "1"`, since Cloud Run needs at
  least one vCPU for more than one request; with 2048 MB or more Cloud Functions gives
  that already.
- The function's code then runs for several requests at once in one JVM: it must be
  thread-safe, e.g. no request data in fields. The Cloudhopper runtime already serves
  concurrent requests on `gcp-cloudrun`.
- The requests of an instance share its `@Function(memory)`: size it for the
  concurrent load. CPU-bound functions are best left at 1.

The outputs `<function>_max_request_concurrency` and `<function>_available_cpu` are
the values Cloud Functions stores.

## One or two Cloud Functions

An HTTP function without a schedule or event trigger is deployed once: as
`<prefix><function>-api`, behind the API Gateway (`apiRegistration.ftl`). A function
with a schedule or an event trigger, or without any trigger, gets the Cloud
Function `<prefix><function>` (`function.ftl`), which Cloud Scheduler, Eventarc or
the push gateway call with a token; with an `@HttpTrigger` as well, it also gets
`<function>-api` for its route.

The outputs `<function>_direct_url`, `<function>_service_account`,
`<function>_min_instance_count` and `<function>_max_instance_count` describe
`<prefix><function>` where it exists, otherwise `<function>-api`.

## Long HTTP requests

API Gateway waits for the function as long as its `@Function(timeout)` (the
`deadline` of the operation's `x-google-backend`; without it, API Gateway gives up
after 15 seconds). A gateway without streaming accepts at most 600 seconds, so an
HTTP function waits at most that long through the gateway, even with a longer
timeout.

## Without the API Gateway

The HTTP functions are public on their own: every `<function>-api` Cloud Function
answers at `https://<region>-<project>.cloudfunctions.net/<prefix><function>-api<path>`,
and authenticated routes check the token in the function, not in the gateway. When a
front proxy routes the requests, the gateway is not needed, for example Firebase
Hosting rewrites (which can target Cloud Functions, but not API Gateway) or a load
balancer with serverless network endpoint groups. Switch it off with

```hcl
cloudhopper_api_gateway = false
```

- The generated Terraform creates no API Gateway API, config or gateway, and the
  deployer needs no API Gateway or Service Management permissions. An existing
  gateway is destroyed by the next `terraform apply`.
- The output `<function>_url` is the URL of the `<function>-api` function with the
  route's path, instead of the gateway's.
- The outputs `<function>_function_name` and `region` name the function for the proxy,
  see [Behind a front proxy](generator-overview.md#behind-a-front-proxy).
- The proxy does the routing the gateway did: it sends each route to its function,
  with the path of the `@HttpTrigger`. A proxy that serves the functions under a
  prefix (for example `/api/...`) must either forward that prefix and declare it in
  the `@HttpTrigger` paths, or remove it.
- Browser preflights go to the functions as well; with `cloudhopper_cors` they answer
  them. A proxy on the same origin as the pages needs no CORS.
- The timeout of a request is the function's `@Function(timeout)` and the proxy's own,
  without the gateway's limit of 600 seconds.

## Logs

Function logs go to Cloud Logging. The project's `_Default` log bucket keeps them for
30 days unless its retention was changed; the generated Terraform does not manage it.

## Sending messages

A function with a [`@Queue`](../guides/writing-functions.md#sending-messages)
parameter needs the dependency `eu.cloudhopper.mc:provider-gcp`; the
archetype adds it. It publishes to the queue's Pub/Sub topic through the Pub/Sub REST
API, with a token of the function's service account from the metadata server, without
the Google client libraries. The generated Terraform passes the topic
(`projects/<project>/topics/<cloudhopper_name_prefix><name>`) as the environment variable
`CLOUDHOPPER_QUEUE_<NAME>_URL`; for a queue declared `existing`, the topic of the queue's
name in the function's project is used. The configuration property
`cloudhopper.queue.<name>.url` (`projects/<project>/topics/<topic>`) names another topic.

The identity of a sending function gets `roles/pubsub.publisher` on exactly the
topics it sends to (`publishers.tf`).

## Push to browsers

Cloud Functions cannot hold WebSocket connections, so the generated Terraform
(`push.tf`) adds a gateway service on Cloud Run for the
[push channels](../guides/writing-functions.md#pushing-to-browsers) of the project:

- **Tickets** point to the gateway: `wss://<gateway>/cloudhopper/push/<channel>`.
  The functions with `@Push` get its URL as `CLOUDHOPPER_PUSH_URL` and the key
  they share with it as `CLOUDHOPPER_PUSH_KEY`, from a secret in Secret Manager
  with 32 random bytes. Their identities may read that secret.
- **`send`** posts the message to the gateway over HTTPS, signed with a token that
  is valid for this message only. A ticket of a browser cannot send. If the
  connection to the gateway cannot be established, as can happen right after a
  function instance starts, `send` tries twice more within about 2 seconds;
  then it throws `PushException`.
- **Connect and disconnect** go from the gateway to the
  `@EventTrigger(source = PUSH)` functions as an HTTP call with an ID token of the
  gateway's service account, which gets `roles/run.invoker` on exactly these
  functions. A call that fails with a network error, 429 or 5xx, as while a
  function starts, is repeated up to four times within about 15 seconds, with the
  same `ce-id`; then the event is dropped.
- **One instance.** The gateway runs as at most one instance, so every message
  reaches every connection. Cloud Run allows up to 1000 requests per instance,
  so that is the most connections at once. A connection lasts at most an hour, the
  request timeout of Cloud Run, and the browser then connects again.
- **Cold start.** By default the gateway scales to zero and starts with the first
  connection. `cloudhopper_push_gateway_min_instances = 1` keeps it running, which
  Cloud Run bills while idle.
- **Image.** `cloudhopper_push_gateway_image` is the container image of the gateway,
  by default `ghcr.io/dukehoff-gmbh/cloudhopper-push-gateway:<Cloudhopper version>`.
  It contains no code of the application and is the same for every project. To use
  an image from your own registry, copy it there and set the variable.
- Pages of any origin can connect: the ticket authorizes the connection, not the
  origin.

## Buckets

A function with a [`@Bucket`](../guides/writing-functions.md#reading-and-writing-buckets)
parameter needs the dependency `eu.cloudhopper.mc:provider-gcp`; the
archetype adds it. It calls the Cloud Storage JSON API with a token of the
function's service account from the metadata server, without the Google client
libraries. The generated Terraform (`buckets.tf`)

- creates the bucket `<cloudhopper_name_prefix><name>` in `gcp_region`, unless a storage trigger of the
  project already creates it, the parameter is `existing`, or the local
  `cloudhopper_bucket_names` names a bucket of your own;
- passes the bucket's name as the environment variable
  `CLOUDHOPPER_BUCKET_<NAME>_NAME` and outputs it as `bucket_<name>`;
- grants the function's identity `roles/storage.objectViewer` on the bucket for
  `READ`, and `roles/storage.objectUser` for `WRITE` and `READ_WRITE`. Cloud
  Storage has no predefined role that writes without reading; the runtime refuses
  the reads that a `WRITE` parameter did not declare.

As for sending messages, give such a function at least 256 MB.

## Tables

A function with a [`@Table`](../guides/writing-functions.md#reading-and-writing-tables)
parameter needs the dependency `eu.cloudhopper.mc:provider-gcp`; the
archetype adds it. Each table is a Firestore database in Native mode. The runtime
calls the Firestore REST API with a token of the function's service account,
without the Google client libraries; an item is the document
`partitions/k<partition>/items/k<sort key>`, its attributes are the document's
fields. The generated Terraform (`tables.tf`)

- creates the database `<project_name>-<name>-<random suffix>` in `gcp_region`,
  unless the parameter is `existing` (then the database ID is the name) or the
  local `cloudhopper_table_names` names a database of your own. Firestore keeps
  the ID of a deleted database for a few minutes, hence the suffix;
- passes the database ID as the environment variable
  `CLOUDHOPPER_TABLE_<NAME>_NAME` and outputs it as `table_<name>`;
- grants the function's identity `roles/datastore.viewer` for `READ`, and
  `roles/datastore.user` for `WRITE` and `READ_WRITE`, with an IAM condition on
  exactly this database. Firestore has no predefined role that writes without
  reading; the runtime refuses the reads that a `WRITE` parameter did not
  declare.

Destroying the deployment deletes the databases it created, with their items.
The project needs the Firestore API (`firestore.googleapis.com`) and, for the
conditional roles, the Cloud Resource Manager API
(`cloudresourcemanager.googleapis.com`). Firestore's free
quota applies to only one database per project, and a project has at most 100
databases unless Google raises the limit.

## Secrets

The Terraform variable `cloudhopper_secrets` maps a property name to a secret in
Secret Manager, by name in the project or as `projects/<project>/secrets/<name>`:

```hcl
cloudhopper_secrets = {
  "report.api-key" = "report-key"
}
```

- Cloud Functions sets the latest version of each secret a function reads as the
  environment variable of the property (`report.api-key` → `REPORT_API_KEY`) when an
  instance starts; no runtime code is involved. A new version reaches new instances.
- The service account of each [identity](#identities-and-permissions) gets
  `roles/secretmanager.secretAccessor` on exactly the secrets its functions read
  (`secrets.tf`). Cloud Functions checks this access when it deploys a function, so
  a missing permission fails the deployment instead of the call.
- `terraform plan` fails if a property is set in both `cloudhopper_config` and
  `cloudhopper_secrets`. A property without `defaultValue` must be in one of the
  two maps.
- Create the secrets yourself, with the Secret Manager API enabled in the project;
  the generated Terraform only references them. Deploying needs permission to grant
  roles on them, e.g. `roles/secretmanager.admin`.

## Identities and permissions

Every [identity](../guides/writing-functions.md#identities-and-permissions) becomes a
service account, `google_service_account.identity_<identity>`, and its functions run
as it instead of the project's default compute service account, which usually has
the role Editor. Service account IDs have 6 to 30 characters, so the ID is
`cloudhopper_name_prefix`, `project_name` and the identity, shortened, with a hash of all
three; the display name is `<project_name> <identity>`.

The generated Terraform grants a service account only what its functions' own
resources need, such as `roles/pubsub.publisher` on the topics they send to, the
storage roles on their buckets and the Firestore roles on their tables. Triggers
(Cloud Scheduler, Eventarc) still run as `cloudscheduler_service_account_email`.
Grant further permissions in your own `.tf` file, to the member of the identity's
service account:

```hcl
resource "google_storage_bucket_iam_member" "reports_reader" {
  bucket = "my-reports"
  role   = "roles/storage.objectViewer"
  member = google_service_account.identity_reporting.member
}
```

The output `identity_<identity>_email` gives the account's email address.

Deploying needs permission to create service accounts (`roles/iam.serviceAccountAdmin`),
to deploy functions that run as them (`roles/iam.serviceAccountUser`), and to grant
roles on topics (`roles/pubsub.admin`). With `@Table`, it also needs to create
Firestore databases (`roles/datastore.owner`) and to grant the conditional roles
on them, which are bindings of the project (`roles/resourcemanager.projectIamAdmin`).

:::note Upgrading from 1.4 or earlier
The functions used to run as the default compute service account. Permissions they got
through it, e.g. Editor, are gone: grant what a function needs to the service account of
its identity.
:::

## Runtime modules

The archetype adds these dependencies to the profile; add them yourself in a project of your own:

| Dependency | Scope | Contains |
|---|---|---|
| `eu.cloudhopper.mc:generator-gcp-terraform` | `provided`: only the annotation processor uses it | Templates and template registration |
| `eu.cloudhopper.mc:provider-gcp` | compile | `GcpCloudFunctionRequestHandler`, the base class of the generated `HttpFunction`s (HTTP calls, Pub/Sub and Cloud Storage events), `GcpMetadata` for the project and access tokens from the metadata server, `@Queue` publishers for Pub/Sub, `@Bucket` stores for Cloud Storage, `@Table` stores for Firestore and `@Push` channels through the push gateway; all without the Google client libraries |
