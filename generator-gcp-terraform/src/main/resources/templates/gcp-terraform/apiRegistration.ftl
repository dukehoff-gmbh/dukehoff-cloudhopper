# Function for API Gateway HTTP trigger (path parameter extraction)
resource "google_cloudfunctions2_function" "${handlerInfo.functionId}_api" {
  name        = "${"$"}{var.cloudhopper_name_prefix}${handlerInfo.functionId}-api"
  location    = var.gcp_region
  description = "API Cloud function for ${handlerInfo.functionId}"

  # cloudhopper-function is the function's ID, the same on every target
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
    service_account_email = google_service_account.identity_${handlerInfo.identity}.email
    available_memory   = "${handlerInfo.memory}Mi"
    timeout_seconds    = ${handlerInfo.timeout}
    min_instance_count = ${handlerInfo.minInstances?c}
    # @Function(maxInstances), otherwise cloudhopper_max_instances; null: the Cloud Functions default
    max_instance_count = <#if handlerInfo.maxInstances gt 0>${handlerInfo.maxInstances?c}<#else>var.cloudhopper_max_instances</#if>
    # cloudhopper_concurrency(_by_function); null CPU: the default of the memory size
    max_instance_request_concurrency = local.cloudhopper_function_${handlerInfo.functionId}_concurrency
    available_cpu                    = local.cloudhopper_function_${handlerInfo.functionId}_cpu
    # the same environment as the function itself (function.ftl)
    environment_variables = local.cloudhopper_function_${handlerInfo.functionId}_environment
<#if handlerInfo.configProperties?has_content>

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
<#if handlerInfo.configProperties?has_content || handlerInfo.pushChannels?has_content>

  # Cloud Functions checks the access to the secrets when it deploys the function
  depends_on = [<#if handlerInfo.configProperties?has_content>google_secret_manager_secret_iam_member.identity_${handlerInfo.identity}_secrets<#if handlerInfo.pushChannels?has_content>, </#if></#if><#if handlerInfo.pushChannels?has_content>google_secret_manager_secret_iam_member.cloudhopper_push_key_${handlerInfo.identity}, google_secret_manager_secret_version.cloudhopper_push_key</#if>]
</#if>
}

# The API function is public: the API Gateway, Firebase Hosting rewrites and browsers call it
# without a token; the application checks the tokens of authenticated routes. A 2nd gen
# function is a Cloud Run service, which checks roles/run.invoker on the service, not
# roles/cloudfunctions.invoker on the function.
resource "google_cloud_run_v2_service_iam_member" "${handlerInfo.functionId}_api_invoker" {
  project  = google_cloudfunctions2_function.${handlerInfo.functionId}_api.project
  location = google_cloudfunctions2_function.${handlerInfo.functionId}_api.location
  name     = google_cloudfunctions2_function.${handlerInfo.functionId}_api.service_config[0].service

  role   = "roles/run.invoker"
  member = "allUsers"
}


# the URL of the route: through the API Gateway, or without it the API function's own URL
output "${handlerInfo.functionId}_url" {
  value = var.cloudhopper_api_gateway ? "https://${"$"}{google_api_gateway_gateway.main[0].default_hostname}${path}" : "${"$"}{google_cloudfunctions2_function.${handlerInfo.functionId}_api.url}${path}"
}

# the name of the Cloud Function that answers the route, for a front proxy such as Firebase
# Hosting rewrites; the region is the output "region"
output "${handlerInfo.functionId}_function_name" {
  value = google_cloudfunctions2_function.${handlerInfo.functionId}_api.name
}
