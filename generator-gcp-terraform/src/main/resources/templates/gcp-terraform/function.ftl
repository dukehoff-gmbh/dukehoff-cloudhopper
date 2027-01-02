<#-- the properties of this function, and those without a default -->
<#assign configNames><#list handlerInfo.configProperties as p>"${p.name}"<#sep>, </#sep></#list></#assign>
<#assign requiredNames><#list handlerInfo.configProperties?filter(p -> p.required) as p>"${p.name}"<#sep>, </#sep></#list></#assign>
# Function-specific resources

# the environment of the function, also of its copy behind the API Gateway (apiRegistration)
locals {
  cloudhopper_function_${handlerInfo.functionId}_environment = merge({
    FUNCTION_MEMORY_MB       = ${handlerInfo.memory}
    # HandlerContext: project, function ID, target and region
    CLOUDHOPPER_PROJECT      = "${tagProject}"
    CLOUDHOPPER_FUNCTION_ID  = "${handlerInfo.functionId}"
    CLOUDHOPPER_TARGET       = "${tagTarget}"
    CLOUDHOPPER_STATS        = var.cloudhopper_stats ? "on" : "off"
    CLOUDHOPPER_STATS_WINDOW = tostring(var.cloudhopper_stats_window)
    CLOUDHOPPER_REGION       = var.gcp_region
    # the runtime removes it from the bucket names of storage events
    CLOUDHOPPER_NAME_PREFIX  = var.cloudhopper_name_prefix
    FUNCTION_TIMEOUT_SECONDS = ${handlerInfo.timeout}
<#list handlerInfo.publishedQueues?filter(q -> !q.existing) as q>
    # @Queue(name = "${q.name}"): the topic, defined in publishers.tf
    ${q.urlEnvironmentName} = local.cloudhopper_topic_${q.name?lower_case?replace("[^a-z0-9_]", "_", "r")}
</#list>
<#if handlerInfo.pushChannels?has_content>
    # @Push: the gateway that holds the connections (push.tf)
    CLOUDHOPPER_PUSH_URL     = local.cloudhopper_push_url
</#if>
<#list handlerInfo.buckets as b>
    # @Bucket(name = "${b.name}"), defined in buckets.tf
    ${b.nameEnvironmentName} = local.cloudhopper_bucket_${b.id}
</#list>
<#list handlerInfo.tables as t>
    # @Table(name = "${t.name}"), defined in tables.tf
    ${t.nameEnvironmentName} = local.cloudhopper_table_${t.id}
</#list>
  }, local.cloudhopper_cors_environment, { for name, value in local.cloudhopper_config : upper(replace(name, "/[^A-Za-z0-9]/", "_")) => value if contains([${configNames}], name) })
  # the requests an instance serves at the same time; above 1 Cloud Run requires one vCPU or more,
  # which Cloud Functions gives from 2 GB of memory on
  cloudhopper_function_${handlerInfo.functionId}_concurrency = lookup(var.cloudhopper_concurrency_by_function, "${handlerInfo.functionId}", var.cloudhopper_concurrency)
  cloudhopper_function_${handlerInfo.functionId}_cpu         = <#if handlerInfo.memory lt 2048>local.cloudhopper_function_${handlerInfo.functionId}_concurrency > 1 ? "1" : null<#else>null</#if>
  cloudhopper_function_${handlerInfo.functionId}_secrets = { for name, ref in local.cloudhopper_secrets : name => ref if contains([${configNames}], name) }
}

<#if handlerInfo.httpOnly>
# An HTTP function without a schedule or event trigger: only its API function (apiRegistration)
# is deployed, the outputs below name that one
<#assign deployed = handlerInfo.functionId + "_api">
<#else>
<#assign deployed = handlerInfo.functionId>
resource "google_cloudfunctions2_function" "${handlerInfo.functionId}" {
  name        = "${"$"}{var.cloudhopper_name_prefix}${handlerInfo.functionId}"
  location    = var.gcp_region
  description = "Cloud function for ${handlerInfo.functionId}"

  # cloudhopper-function is the function's ID, the same on every target; cloudhopper-identity
  # the identity given in @Function(identity), empty without one
  labels = merge(local.cloudhopper_labels, {
    "cloudhopper-identity" = substr(lower(replace("${unit}", "/[^-_a-zA-Z0-9]/", "-")), 0, 63)
    "cloudhopper-function" = substr(lower(replace("${handlerInfo.functionId}", "/[^-_a-zA-Z0-9]/", "-")), 0, 63)
  })

  build_config {
    runtime     = "java21"
    entry_point = "${handlerWrapperFullyQualifiedName}"
    source {
      storage_source {
        bucket = google_storage_bucket.function_bucket.name
        object = google_storage_bucket_object.shared_function_archive.name
      }
    }
  }

  service_config {
    # the service account of the function's identity
    service_account_email = google_service_account.identity_${handlerInfo.identity}.email
    available_memory   = "${handlerInfo.memory}Mi"
    timeout_seconds    = ${handlerInfo.timeout}
    min_instance_count = ${handlerInfo.minInstances?c}
    # @Function(maxInstances), otherwise cloudhopper_max_instances; null: the Cloud Functions default
    max_instance_count = <#if handlerInfo.maxInstances gt 0>${handlerInfo.maxInstances?c}<#else>var.cloudhopper_max_instances</#if>
    # cloudhopper_concurrency(_by_function); null CPU: the default of the memory size
    max_instance_request_concurrency = local.cloudhopper_function_${handlerInfo.functionId}_concurrency
    available_cpu                    = local.cloudhopper_function_${handlerInfo.functionId}_cpu
    environment_variables = local.cloudhopper_function_${handlerInfo.functionId}_environment
<#if configNames?has_content>

    # the secrets of the properties the function reads, set by Cloud Functions from Secret Manager
    dynamic "secret_environment_variables" {
      for_each = local.cloudhopper_function_${handlerInfo.functionId}_secrets
      content {
        key        = upper(replace(secret_environment_variables.key, "/[^A-Za-z0-9]/", "_"))
        project_id = length(split("/", secret_environment_variables.value)) == 4 ? split("/", secret_environment_variables.value)[1] : var.gcp_project_id
        secret     = element(split("/", secret_environment_variables.value), length(split("/", secret_environment_variables.value)) - 1)
        version    = "latest"
      }
    }
</#if>
<#if handlerInfo.pushChannels?has_content>

    # @Push: the key the function shares with the push gateway (push.tf)
    secret_environment_variables {
      key        = "CLOUDHOPPER_PUSH_KEY"
      project_id = var.gcp_project_id
      secret     = google_secret_manager_secret.cloudhopper_push_key.secret_id
      version    = "latest"
    }
</#if>
  }
<#if configNames?has_content || handlerInfo.pushChannels?has_content>

  # Cloud Functions checks the access to the secrets when it deploys the function
  depends_on = [<#if configNames?has_content>google_secret_manager_secret_iam_member.identity_${handlerInfo.identity}_secrets<#if handlerInfo.pushChannels?has_content>, </#if></#if><#if handlerInfo.pushChannels?has_content>google_secret_manager_secret_iam_member.cloudhopper_push_key_${handlerInfo.identity}, google_secret_manager_secret_version.cloudhopper_push_key</#if>]
</#if>
<#if configNames?has_content>

  lifecycle {
<#if requiredNames?has_content>
    precondition {
      condition     = alltrue([for name in [${requiredNames}] : contains(keys(local.cloudhopper_config), name) || contains(keys(local.cloudhopper_secrets), name)])
      error_message = "Function ${handlerInfo.functionId} reads configuration properties without a default that neither cloudhopper_config, cloudhopper_secrets nor cloudhopper_extra_config/cloudhopper_extra_secrets sets: ${"$"}{join(", ", [for name in [${requiredNames}] : name if !contains(keys(local.cloudhopper_config), name) && !contains(keys(local.cloudhopper_secrets), name)])}"
    }
</#if>
    precondition {
      condition     = length(local.cloudhopper_duplicate_properties) == 0
      error_message = "Properties are set more than once in cloudhopper_config, cloudhopper_secrets, cloudhopper_extra_config and cloudhopper_extra_secrets: ${"$"}{join(", ", local.cloudhopper_duplicate_properties)}"
    }
  }
</#if>
}


resource "google_cloud_run_v2_service_iam_member" "${handlerInfo.functionId}_invoker" {
  project        = google_cloudfunctions2_function.${handlerInfo.functionId}.project
  location       = google_cloudfunctions2_function.${handlerInfo.functionId}.location
  name           = google_cloudfunctions2_function.${handlerInfo.functionId}.service_config[0].service

  role   = "roles/run.invoker"
  member = "serviceAccount:${"$"}{var.cloudscheduler_service_account_email}"
}
</#if>


output "${handlerInfo.functionId}_direct_url" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].uri
}

output "${handlerInfo.functionId}_service_account" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].service_account_email
}

output "${handlerInfo.functionId}_max_instance_count" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].max_instance_count
}

output "${handlerInfo.functionId}_max_request_concurrency" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].max_instance_request_concurrency
}

output "${handlerInfo.functionId}_available_cpu" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].available_cpu
}

output "${handlerInfo.functionId}_min_instance_count" {
  value = google_cloudfunctions2_function.${deployed}.service_config[0].min_instance_count
}
