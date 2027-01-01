# Shared resources for Azure Functions

# Terraform versions the generated files are tested with (1.x). The provider versions
# belong in your own main.tf: Terraform allows only one required_providers block per directory.
terraform {
  required_version = ">= 1.5.0, < 2.0.0"
}

# The directory of the built artifact. By default the Maven target directory, relative to this
# module, so that the configuration also works from another directory or machine (e.g. a CI job
# that checked out the build's target directory).
# The statistics line of each instance (CLOUDHOPPER-STATS) and its warnings (CLOUDHOPPER-WARN) in
# the logs; see "Statistics and warnings" in the docs.
# Prefix of the names of the generated resources (resource group, storage accounts, plan,
# function apps, Application Insights), e.g. "dev-": keeps several deployments in one
# subscription apart, together with project_name and environment. Changing it replaces the
# resources.
variable "cloudhopper_name_prefix" {
  description = "Prefix of the names of the generated resources, e.g. to keep several deployments in one subscription apart"
  type        = string
  default     = ""
}

locals {
  # the function apps: <prefix><project_name>-<environment>[-<identity>] (api_apps.tf)
  cloudhopper_app_base = "${r'${var.cloudhopper_name_prefix}${var.project_name}-${var.environment}'}"
  # storage account names: 3 to 24 lowercase letters and digits, global
  cloudhopper_storage_base = lower(replace("${r'${var.cloudhopper_name_prefix}${var.project_name}'}", "/[^a-zA-Z0-9]/", ""))
}

# The most instances each function app (one per identity) scales out to: the cap on its cost under
# load. null (the default) leaves the plan's limit.
variable "cloudhopper_max_instances" {
  description = "Maximum number of instances of each function app; null: the plan's limit"
  type        = number
  default     = null
}

variable "cloudhopper_stats" {
  description = "Write the CLOUDHOPPER-STATS line and the CLOUDHOPPER-WARN warnings of the functions to their logs"
  type        = bool
  default     = true
}

variable "cloudhopper_stats_window" {
  description = "The window of the CLOUDHOPPER-STATS line, in seconds"
  type        = number
  default     = 60
}

# CORS for browsers on other origins: the origins allowed to call the HTTP routes and what they
# may send; null (the default) sends no CORS headers. See "CORS" in the docs.
variable "cloudhopper_cors" {
  description = "CORS of the HTTP routes: allowed origins (or [\"*\"]), methods and headers ([\"*\"]: any), headers the browser may read, preflight cache time in seconds, and whether requests may carry credentials"
  type = object({
    allow_origins     = list(string)
    allow_methods     = optional(list(string), ["*"])
    allow_headers     = optional(list(string), ["*"])
    expose_headers    = optional(list(string), [])
    max_age           = optional(number, 0)
    allow_credentials = optional(bool, false)
  })
  default = null

  validation {
    condition     = var.cloudhopper_cors == null ? true : length(var.cloudhopper_cors.allow_origins) > 0 && !(var.cloudhopper_cors.allow_credentials && contains(var.cloudhopper_cors.allow_origins, "*"))
    error_message = "cloudhopper_cors needs at least one origin in allow_origins, and with allow_credentials the origins must be listed: browsers do not send credentials to \"*\"."
  }
}

# Tags of your own for the generated functions, e.g. { "cost-center" = "4711" }; the tags
# cloudhopper:* (project, version, target, identity, function) are always set and take precedence.
variable "cloudhopper_tags" {
  description = "Tags of your own for the generated functions; cloudhopper:* tags take precedence"
  type        = map(string)
  default     = {}
}

locals {
  # the tags every generated function carries; the generated files add identity and function
  cloudhopper_tags = merge(var.cloudhopper_tags, {
    "cloudhopper:project"           = "${tagProject}"
    "cloudhopper:project-version"   = "${tagProjectVersion}"
    "cloudhopper:framework-version" = "${tagFrameworkVersion}"
    "cloudhopper:target"            = "${tagTarget}"
  })
}

variable "cloudhopper_artifact_dir" {
  description = "Directory of the built artifact (jar or zip); empty: the Maven target directory relative to this module"
  type        = string
  default     = ""
}

locals {
  cloudhopper_artifact_dir = var.cloudhopper_artifact_dir != "" ? var.cloudhopper_artifact_dir : "${"$"}{path.module}/${artifactDir}"
}

# Values of the configuration properties the functions read with @ConfigProperty, by property
# name, e.g. { "report.bucket" = "my-reports" }. All functions run in one function app and get all of them as environment variables
# (report.bucket → REPORT_BUCKET).
variable "cloudhopper_config" {
  description = "Values of the functions' configuration properties (@ConfigProperty), by property name"
  type        = map(string)
  default     = {}
}

# Secrets the functions read with @ConfigProperty, by property name: the resource ID of a Key Vault
# secret without version (azurerm_key_vault_secret.<name>.resource_versionless_id), e.g.
# { "report.api-key" = "/subscriptions/.../resourceGroups/.../providers/Microsoft.KeyVault/vaults/my-vault/secrets/report-key" }.
# Only the reference is deployed; the functions read the value at runtime with the function app's
# managed identity, which gets "Key Vault Secrets User" on exactly these secrets (vaults with
# Azure RBAC).
variable "cloudhopper_secrets" {
  description = "Key Vault secrets (resource ID without version) of the functions' configuration properties (@ConfigProperty), by property name"
  type        = map(string)
  default     = {}

  validation {
    condition     = alltrue([for id in values(var.cloudhopper_secrets) : can(regex("^/subscriptions/[^/]+/resourceGroups/[^/]+/providers/Microsoft.KeyVault/vaults/[^/]+/secrets/[^/]+$", id))])
    error_message = "Each value of cloudhopper_secrets must be the resource ID of a Key Vault secret without version: /subscriptions/<id>/resourceGroups/<group>/providers/Microsoft.KeyVault/vaults/<vault>/secrets/<name>"
  }
}

# Values from the project's own Terraform. The generated files and your own .tf files form one
# module, and a variable cannot refer to its resources or data sources. To pass such values,
# redefine these locals in an override file (override.tf or <name>_override.tf next to main.tf):
#   locals {
#     cloudhopper_extra_config  = { "auth.client-id" = <resource>.<name>.<attribute> }
#     cloudhopper_extra_secrets = { "report.api-key" = <reference to a secret> }
#   }
# A property may be set only once in cloudhopper_config, cloudhopper_secrets and these locals.
locals {
  cloudhopper_extra_config  = {}
  cloudhopper_extra_secrets = {}

  # what the functions get
  cloudhopper_config  = merge(var.cloudhopper_config, local.cloudhopper_extra_config)
  cloudhopper_secrets = merge(var.cloudhopper_secrets, local.cloudhopper_extra_secrets)
  # properties set more than once, checked by a precondition
  cloudhopper_duplicate_properties = sort(setunion(
    setintersection(keys(var.cloudhopper_config), keys(local.cloudhopper_extra_config)),
    setintersection(keys(var.cloudhopper_secrets), keys(local.cloudhopper_extra_secrets)),
    setintersection(keys(local.cloudhopper_config), keys(local.cloudhopper_secrets))))
}


resource "azurerm_resource_group" "function_rg" {
  name     = "${r"${var.cloudhopper_name_prefix}${var.project_name}-${var.environment}"}-rg"
  location = var.azure_region
}

# The functions' data: the containers of @Bucket and storage triggers, the tables of @Table and
# the queues. The function apps reach it with their managed identities, which have roles on
# exactly the containers, tables and queues of their functions (storage_permissions.tf), not
# with the account key.
resource "azurerm_storage_account" "function_storage" {
  name                     = "${r'${substr(local.cloudhopper_storage_base, 0, 24 - length(var.environment))}${var.environment}'}"
  resource_group_name      = azurerm_resource_group.function_rg.name
  location                 = azurerm_resource_group.function_rg.location
  account_tier             = "Standard"
  account_replication_type = "LRS"
}

# The Functions host's own storage (AzureWebJobsStorage: keys, timer leases, queue trigger
# bookkeeping). The apps have its account key, so it holds nothing of the functions' data.
resource "azurerm_storage_account" "host_storage" {
  name                     = "${r'${substr(local.cloudhopper_storage_base, 0, 20 - length(var.environment))}${var.environment}host'}"
  resource_group_name      = azurerm_resource_group.function_rg.name
  location                 = azurerm_resource_group.function_rg.location
  account_tier             = "Standard"
  account_replication_type = "LRS"
}

resource "azurerm_service_plan" "function_plan" {
  name                = "${r"${var.cloudhopper_name_prefix}${var.project_name}-${var.environment}"}-plan"
  resource_group_name = azurerm_resource_group.function_rg.name
  location            = azurerm_resource_group.function_rg.location
  os_type             = "Linux"
  sku_name            = "Y1" # This is the consumption plan
}

resource "azurerm_storage_container" "function_container" {
  name                  = "function-container"
  storage_account_id    = azurerm_storage_account.function_storage.id
  container_access_type = "private"
  depends_on            = [azurerm_storage_account.function_storage]
}

locals {
  cloudhopper_archive_file = "${"$"}{local.cloudhopper_artifact_dir}/${handlerInfo.artifactId}-${handlerInfo.version}-${handlerInfo.classifier}.zip"
}

# Shared package for all functions. Its name contains the MD5 of its content: the function apps
# run it from its URL (WEBSITE_RUN_FROM_PACKAGE), so a rebuilt package with the same version is a
# new blob and a new URL, and the apps restart with it.
resource "azurerm_storage_blob" "function_code" {
  name                   = "${handlerInfo.artifactId}-${handlerInfo.version}-${handlerInfo.classifier}-${"$"}{filemd5(local.cloudhopper_archive_file)}.zip"
  storage_container_id   = azurerm_storage_container.function_container.id
  type                   = "Block"
  source                 = local.cloudhopper_archive_file
  depends_on             = [azurerm_storage_container.function_container]

  # the apps move to the new package before the old one is deleted
  lifecycle {
    create_before_destroy = true
  }
}

data "azurerm_storage_account_blob_container_sas" "function_zip_sas" {
  connection_string = azurerm_storage_account.function_storage.primary_connection_string
  container_name    = azurerm_storage_container.function_container.name

  start  = "2024-01-01"
  expiry = "2099-01-01"

  permissions {
    read   = true
    list   = false
    add    = false
    create = false
    write  = false
    delete = false
  }
}

# The function apps, one per identity (@Function(identity)), are in api_apps.tf.

resource "azurerm_application_insights" "function_app_insights" {
  name                = "${"$"}{var.cloudhopper_name_prefix}${"$"}{var.project_name}-${"$"}{var.environment}-ai"
  location            = azurerm_resource_group.function_rg.location
  resource_group_name = azurerm_resource_group.function_rg.name
  application_type    = "web"
  retention_in_days   = var.log_retention_days
}

variable "log_retention_days" {
  description = "Days Application Insights keeps the functions' telemetry and logs"
  type        = number
  default     = 30
  validation {
    condition     = contains([30, 60, 90, 120, 180, 270, 365, 550, 730], var.log_retention_days)
    error_message = "Application Insights accepts 30, 60, 90, 120, 180, 270, 365, 550 or 730 days."
  }
}


output "application_insights_name" {
  value = azurerm_application_insights.function_app_insights.name
}
output "resource_group_name" {
  value = azurerm_resource_group.function_rg.name
}

output "function_storage_name" {
  value = azurerm_storage_account.function_storage.name
}

output "function_storage_primary_access_key" {
  value     = azurerm_storage_account.function_storage.primary_access_key
  sensitive = true
}

output "function_plan_id" {
  value = azurerm_service_plan.function_plan.id
}

output "shared_zip_url" {
  value = azurerm_storage_blob.function_code.url
}
