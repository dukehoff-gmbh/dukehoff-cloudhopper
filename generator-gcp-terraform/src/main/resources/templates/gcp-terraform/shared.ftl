# Shared resources for GCP functions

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
# Prefix of the names of the generated resources (functions, topics, buckets, triggers, jobs,
# service accounts, API), e.g. "dev-": keeps several deployments in one project apart. Resources
# declared with existing = true keep their names. Changing it replaces the resources.
variable "cloudhopper_name_prefix" {
  description = "Prefix of the names of the generated resources, e.g. to keep several deployments in one project apart"
  type        = string
  default     = ""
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

# The API Gateway in front of the HTTP functions. false creates no gateway: a front proxy such as
# Firebase Hosting rewrites or a load balancer calls the public <function>-api functions directly,
# and the <function>_url outputs are their URLs. See "Without the API Gateway" in the docs.
variable "cloudhopper_api_gateway" {
  description = "Create the API Gateway in front of the HTTP functions; false when a front proxy calls the functions directly"
  type        = bool
  default     = true
}

# The maximum number of instances of each function without @Function(maxInstances): the cap on its
# cost under load. null (the default) leaves the Cloud Functions default.
variable "cloudhopper_max_instances" {
  description = "Maximum number of instances of each function without @Function(maxInstances); null: the Cloud Functions default"
  type        = number
  default     = null
}

# Requests an instance of a function serves at the same time. 1, the Cloud Functions default, suits
# CPU-bound functions; functions that mostly wait for I/O need fewer instances with more. Above 1 the
# function gets at least one vCPU, as Cloud Run requires, and its code must be thread-safe.
variable "cloudhopper_concurrency" {
  description = "Requests an instance of a function serves at the same time, unless cloudhopper_concurrency_by_function sets it"
  type        = number
  default     = 1

  validation {
    condition     = var.cloudhopper_concurrency >= 1 && var.cloudhopper_concurrency <= 1000
    error_message = "cloudhopper_concurrency must be between 1 and 1000."
  }
}

# The concurrency of single functions, by function ID (the @Function name in lower case), e.g.
# { search = 40 }; the others get cloudhopper_concurrency
variable "cloudhopper_concurrency_by_function" {
  description = "Requests an instance of the function serves at the same time, by function ID (the @Function name in lower case)"
  type        = map(number)
  default     = {}

  validation {
    condition     = alltrue([for n in values(var.cloudhopper_concurrency_by_function) : n >= 1 && n <= 1000])
    error_message = "The values of cloudhopper_concurrency_by_function must be between 1 and 1000."
  }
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

# the CORS policy as the functions read it (eu.cloudhopper.mc.runtime.CorsPolicy)
locals {
  cloudhopper_cors_environment = var.cloudhopper_cors == null ? {} : {
    CLOUDHOPPER_CORS_ALLOW_ORIGINS     = join(",", var.cloudhopper_cors.allow_origins)
    CLOUDHOPPER_CORS_ALLOW_METHODS     = join(",", var.cloudhopper_cors.allow_methods)
    CLOUDHOPPER_CORS_ALLOW_HEADERS     = join(",", var.cloudhopper_cors.allow_headers)
    CLOUDHOPPER_CORS_EXPOSE_HEADERS    = join(",", var.cloudhopper_cors.expose_headers)
    CLOUDHOPPER_CORS_MAX_AGE           = tostring(var.cloudhopper_cors.max_age)
    CLOUDHOPPER_CORS_ALLOW_CREDENTIALS = tostring(var.cloudhopper_cors.allow_credentials)
  }
}

# Labels of your own for the generated functions, e.g. { "cost-center" = "4711" }; the labels
# cloudhopper-* (project, version, target, identity, function) are always set and take precedence.
variable "cloudhopper_labels" {
  description = "Labels of your own for the generated functions; cloudhopper-* labels take precedence"
  type        = map(string)
  default     = {}
}

locals {
  # the labels every generated function carries; the generated files add identity and function.
  # A label value allows only lowercase letters, digits, - and _ (1.11.0 becomes 1-11-0).
  cloudhopper_labels = merge(var.cloudhopper_labels, { for key, value in {
    "cloudhopper-project"           = "${tagProject}"
    "cloudhopper-project-version"   = "${tagProjectVersion}"
    "cloudhopper-framework-version" = "${tagFrameworkVersion}"
    "cloudhopper-target"            = "${tagTarget}"
  } : key => substr(lower(replace(value, "/[^-_a-zA-Z0-9]/", "-")), 0, 63) })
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
# name, e.g. { "report.bucket" = "my-reports" }. Functions get them as environment variables
# (report.bucket → REPORT_BUCKET).
variable "cloudhopper_config" {
  description = "Values of the functions' configuration properties (@ConfigProperty), by property name"
  type        = map(string)
  default     = {}
}

# Secrets the functions read with @ConfigProperty, by property name: a Secret Manager secret, by
# name in this project or as projects/<project>/secrets/<name>, e.g. { "report.api-key" = "report-key" }.
# Only the reference is deployed; Cloud Functions sets the latest version as an environment
# variable of the function (report.api-key → REPORT_API_KEY), and the service account of each
# identity may read exactly the secrets of the properties its functions read.
variable "cloudhopper_secrets" {
  description = "Secret Manager secrets (name or projects/<project>/secrets/<name>) of the functions' configuration properties (@ConfigProperty), by property name"
  type        = map(string)
  default     = {}

  validation {
    condition     = alltrue([for ref in values(var.cloudhopper_secrets) : can(regex("^([A-Za-z0-9_-]+|projects/[^/]+/secrets/[A-Za-z0-9_-]+)$", ref))])
    error_message = "Each value of cloudhopper_secrets must be a Secret Manager secret: <name> or projects/<project>/secrets/<name>"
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


<#noparse>
# Cloud Storage bucket names are global across all GCP projects. The default ends with the ID of
# the provider's project, shortened to 63 characters at the front part, so that two projects with
# the same project_name and environment do not collide.
variable "function_bucket_name" {
  description = "Name of the bucket of the function archives; null: <cloudhopper_name_prefix><project_name>-<environment>-functions-<GCP project ID>"
  type        = string
  default     = null
}

data "google_client_config" "cloudhopper_function_bucket" {}

locals {
  cloudhopper_function_bucket_suffix = "-${data.google_client_config.cloudhopper_function_bucket.project}"
  cloudhopper_function_bucket_name = coalesce(var.function_bucket_name, "${trimsuffix(substr("${var.cloudhopper_name_prefix}${var.project_name}-${var.environment}-functions", 0, 63 - length(local.cloudhopper_function_bucket_suffix)), "-")}${local.cloudhopper_function_bucket_suffix}")
}

# Shared storage bucket for all function JARs
resource "google_storage_bucket" "function_bucket" {
  name     = local.cloudhopper_function_bucket_name
  location = var.gcp_region
}
</#noparse>

locals {
  cloudhopper_archive_file = "${"$"}{local.cloudhopper_artifact_dir}/${handlerInfo.artifactId}-${handlerInfo.version}-${handlerInfo.classifier}.zip"
}

# Shared archive for all functions. Its name contains the MD5 of its content: the functions
# reference the object by name, so a rebuilt archive with the same version is a new object and
# a changed function definition, and Cloud Functions builds it.
resource "google_storage_bucket_object" "shared_function_archive" {
  name   = "${handlerInfo.artifactId}-${handlerInfo.version}-${handlerInfo.classifier}-${"$"}{filemd5(local.cloudhopper_archive_file)}.zip"
  bucket = google_storage_bucket.function_bucket.name
  source = local.cloudhopper_archive_file

  # the functions move to the new object before the old one is deleted
  lifecycle {
    create_before_destroy = true
  }
}

# the region of the functions, for a front proxy that names them (<function>_function_name)
output "region" {
  value = var.gcp_region
}
