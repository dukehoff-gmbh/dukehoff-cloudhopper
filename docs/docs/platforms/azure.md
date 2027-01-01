---
title: Azure Functions
sidebar_label: Azure Functions
---

# Azure Functions

The profile `azure-terraform` deploys the functions into Azure function apps (one per [identity](#identities)) on
the consumption plan, with Terraform for the infrastructure: HTTP routes of the
function app, timer triggers for schedules, Storage queues and Event Grid for
events. Set up the subscription and the tools with the
[Azure setup guide](../setup/azure-prerequisites.md).

## What is generated

| Template | Output | Purpose |
|---|---|---|
| `function.ftl` | Java | HTTP-triggered function class per function |
| `apiIntegrationClass.ftl` | Java | Function class for an `@HttpTrigger` route |
| `schedule.ftl` | Java | Function class with `@TimerTrigger` |
| `queueFunction.ftl` | Java | Function class with `@QueueTrigger`, for queue messages and blob events |
| `shared.ftl` | Terraform | Resource group, storage accounts for the functions' data and for the host, consumption plan, Application Insights, and the package; the package's blob name contains the MD5 of its content, so that a rebuilt package is deployed also with an unchanged version |
| `apps.ftl` | Terraform | One function app per identity, with a managed identity |
| `output.ftl` | Terraform | Outputs with the function URLs |
| `queue.ftl` | Terraform | Storage queue, its poison queue and the trigger's role on them |
| `storage.ftl` | Terraform | Blob container, event queue and Event Grid subscription |
| `buckets.ftl`, `tables.ftl` | Terraform | Blob containers of `@Bucket`, tables of `@Table` |
| `permissions.ftl` | Terraform | Roles of each function app on its containers, tables and queues (`storage_permissions.tf`) |

## Storage and permissions

The functions' data, the containers, tables and queues, is in one storage account
(`function_storage`). The function apps reach it with their managed identities, not with
the account key: each app (one per [identity](#identities)) gets a role on exactly the
containers, tables and queues of its functions, by the declared `access`:

| Use | Role, on the container, table or queue |
|---|---|
| `@Bucket`, `READ` | Storage Blob Data Reader |
| `@Bucket`, `WRITE` or `READ_WRITE` | Storage Blob Data Contributor |
| `@Table`, `READ` | Storage Table Data Reader |
| `@Table`, `WRITE` or `READ_WRITE` | Storage Table Data Contributor |
| `@Queue` | Storage Queue Data Message Sender |
| Queue or storage trigger | Storage Queue Data Contributor on its queue and poison queue |

Azure has no role that writes without reading; the runtime refuses the operations a
parameter did not declare. The Functions host keeps its own state (keys, timer leases) in
a second account, `host_storage`, whose key the apps have as `AzureWebJobsStorage`; it holds
none of the functions' data. The setting `CloudhopperStorage__accountName` names the data
account, for the runtime and for the queue triggers (connection `CloudhopperStorage`).

A new role assignment can take a few minutes to take effect. Until then, Storage refuses
the requests of a function; the runtime sends a refused request again for up to two
minutes. Deploying needs permission to create role assignments, as for
[secrets](#secrets); if that permission is limited by a condition to certain roles, it must
include the roles in the table.

When testing locally, e.g. with Azurite, the runtime uses the connection string
`CloudhopperStorage`, or `AzureWebJobsStorage` without one, with its account key.

Deployments made before 1.14.0 kept the data and the host's state in `function_storage`;
they keep the data there. A queue's poison queue that the host created there already must
be imported (`terraform import`) before the next apply.

On Azure, triggers are Java annotations on generated classes; Terraform
creates the infrastructure they bind to.

## Instances

All functions of an identity run in one function app, so the limit is per app: the
variable `cloudhopper_max_instances` sets `app_scale_limit`, the most instances each
function app scales out to; `null` (the default) is the plan's limit.
`@Function(minInstances)` and `@Function(maxInstances)` are not applied.

## Logs

The variable `log_retention_days` (default `30`) sets how long Application Insights
keeps telemetry and logs. Application Insights accepts 30, 60, 90, 120, 180, 270, 365,
550 or 730 days. Before, the Azure default of 90 days applied.

## Sending messages

A function with a [`@Queue`](../guides/writing-functions.md#sending-messages)
parameter needs the dependency `eu.cloudhopper.mc:provider-azure`; the
archetype adds it. It sends to the Storage queue of that name in the function app's
storage account, with a token of the app's managed identity, without the Azure SDK. A message can be at most 64 KiB after Base64
encoding, and the Queue service has no batches, so `sendAll` sends one request per
message. Queues of other storage accounts (`existing = true`) are not supported yet.

## Buckets

A function with a [`@Bucket`](../guides/writing-functions.md#reading-and-writing-buckets)
parameter needs the dependency `eu.cloudhopper.mc:provider-azure`; the
archetype adds it. A bucket is the blob container of that name in the
functions' storage account, which the generated Terraform creates (`buckets.tf`) unless
a storage trigger of the project already does. The runtime calls the Blob service
REST API with a token of the app's managed identity, without the Azure SDK. The
declared `access` is enforced by the runtime and by the app's role on the container
(see [Storage and permissions](#storage-and-permissions)). Containers of
other storage accounts (`existing = true`) and `cloudhopper_bucket_names` are not
supported yet.

## Tables

A function with a [`@Table`](../guides/writing-functions.md#reading-and-writing-tables)
parameter needs the dependency `eu.cloudhopper.mc:provider-azure`; the
archetype adds it. A table is the table of that name in Table Storage of the
functions' storage account, which the generated Terraform creates
(`tables.tf`). The runtime calls the Table service REST API with a token of the
app's managed identity, without the Azure SDK. The partition key
is the entity's `PartitionKey`, the sort key its `RowKey`; strings, booleans,
`Long` and `Double` are properties of the attribute's name, lists and maps are
stored as JSON in the property `_<name>`. As for buckets, the declared `access` is
enforced by the runtime and by the app's role on the table. Tables of other storage accounts
(`existing = true`) are not supported yet.

Destroying the deployment deletes the tables, with their items.

## Secrets

The Terraform variable `cloudhopper_secrets` maps a property name to a secret in
Azure Key Vault, by the secret's resource ID without version
(`azurerm_key_vault_secret.<name>.resource_versionless_id`):

```hcl
cloudhopper_secrets = {
  "report.api-key" = "/subscriptions/<id>/resourceGroups/<group>/providers/Microsoft.KeyVault/vaults/<vault>/secrets/report-key"
}
```

- The function app gets a system-assigned managed identity, and the identity gets
  the role **Key Vault Secrets User** on exactly these secrets. The vault must use
  Azure RBAC (`rbac_authorization_enabled = true`); vaults with access policies are
  not supported. The output `function_app_principal_id` names the identity, e.g. to
  grant it further access.
- The app gets the URIs of the secrets in the setting `CLOUDHOPPER_SECRETS`. On
  first access, `provider-azure` reads a value from Key Vault with a token of the
  managed identity, without the Azure SDK, and keeps it for the life of the
  instance. A new role assignment can take a few minutes to take effect; until
  then, the read is retried for about a minute.
- Every function app (one per [identity](#identities)) gets read access to the secrets.
- Deploying needs permission to create role assignments, e.g. the role *Role
  Based Access Control Administrator* (or *User Access Administrator*) in addition
  to *Contributor*.
- `terraform plan` fails if a property is set in both `cloudhopper_config` and
  `cloudhopper_secrets`.

The functions read the secret themselves instead of through Key Vault references in
the app settings: the platform resolves those when the app starts, and a role
assignment that has not taken effect yet leaves the reference text as the value
until the next refresh.

## Identities

Every identity (`@Function(identity = "...")`) gets a function app of its own,
`<cloudhopper_name_prefix><project_name>-<environment>-<identity>`, with a system-assigned
managed identity; the functions without an identity run in
`<cloudhopper_name_prefix><project_name>-<environment>`. App names are global
(`<name>.azurewebsites.net`) and have at most 60 characters; `terraform plan` fails on a
longer one. All apps run the same package, and each
runs only the functions of its identity (the host's `functions` list,
`AzureFunctionsJobHost__functions__<n>`), so a function is not reachable through another
app. The outputs `function_app_principal_ids` (the object ID of each app's managed identity,
by identity; `""` for the default app) and `function_app_hostnames` let your own Terraform
grant an identity further access. Each app reaches only the containers, tables and queues of
its functions ([Storage and permissions](#storage-and-permissions)). The apps share the
storage accounts and the plan.

## Runtime modules

The archetype adds these dependencies to the profile; add them yourself in a project of your own:

| Dependency | Scope | Contains |
|---|---|---|
| `eu.cloudhopper.mc:generator-azure-terraform` | `provided`: only the annotation processor uses it | Templates and template registration |
| `eu.cloudhopper.mc:provider-azure` | compile | `AzureBaseFunctionWrapper`, the base class of the generated function classes (HTTP, timer and queue triggers), `StorageAccount`, which authorizes Storage requests with the managed identity (or an account key when testing locally), the `ConfigSource` that reads secrets from Key Vault, `@Queue` publishers for Storage queues, `@Bucket` stores for blob containers and `@Table` stores for Table Storage; all without the Azure SDK |
| `com.microsoft.azure.functions:azure-functions-java-library` | compile | The trigger annotations of the generated classes |
