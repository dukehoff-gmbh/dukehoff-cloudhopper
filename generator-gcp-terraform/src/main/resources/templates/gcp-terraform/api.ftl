<#-- the API only for projects with HTTP functions -->
<#if lambdaMetaMap?has_content>
<#-- Step 1: Group keys by path -->
<#assign pathMap = {} />
<#list lambdaMetaMap?keys as key>
  <#assign path = lambdaMetaMap[key]["path"]>
  <#assign existing = pathMap[path]![]>
  <#assign pathMap = pathMap + { (path): existing + [key] }>
</#list>

locals {
  openapi_description = <<EOF
{
  "swagger": "2.0",
  "info": {
    "title": "Cloudhopper Generated API",
    "version": "1.0"
  },
  "paths": {
<#list pathMap?keys as path>
    "${path}": {
<#list pathMap[path] as key>
      "${lambdaMetaMap[key]['method']?lower_case}":
      ${"$"}{templatefile("${"$"}{path.module}/api-routes/${lambdaMetaMap[key]['functionId']}_api_apiIntegration.json", {
        region  = var.gcp_region,
        project = var.gcp_project_id,
        prefix  = var.cloudhopper_name_prefix
      })}<#if key_has_next>,</#if>
</#list>
<#-- with cloudhopper_cors, the gateway passes the browsers' preflights to a function of the
     path, which answers them without calling the function (CorsPolicy) -->
<#assign corsFunction = lambdaMetaMap[pathMap[path][0]]['functionId']>
%{ if var.cloudhopper_cors != null ~}
      ,
      "options": {
        "operationId": "${corsFunction}_cors",
<#if path?contains("{")>
        "parameters": [
<#list path?matches(r"\{([^}]+)\}") as p>
          { "name": "${p?groups[1]}", "in": "path", "required": true, "type": "string" }<#sep>,</#sep>
</#list>
        ],
</#if>
        "responses": { "default": { "description": "CORS preflight" } },
        "x-google-backend": {
          "address": "https://${"$"}{var.gcp_region}-${"$"}{var.gcp_project_id}.cloudfunctions.net/${"$"}{var.cloudhopper_name_prefix}${corsFunction}-api",
          "protocol": "h2",
          "path_translation": "APPEND_PATH_TO_ADDRESS"
        }
      }
%{ endif ~}
    }<#if path_has_next>,</#if>
</#list>
  }
}
EOF
}

# the OpenAPI description the API config is created from
output "api_openapi_description" {
  value = local.openapi_description
}

resource "local_file" "openapi_debug" {
  count    = var.cloudhopper_api_gateway ? 1 : 0
  content  = local.openapi_description
  filename = "./openapi-debug.json"
}

# with cloudhopper_api_gateway = false none of the gateway's resources is created
resource "google_api_gateway_api" "api" {
  count    = var.cloudhopper_api_gateway ? 1 : 0
  provider = google-beta
  api_id = "${"$"}{var.cloudhopper_name_prefix}${"$"}{var.gcp_project_id}-api"
  project = var.gcp_project_id
  display_name = "${"$"}{var.cloudhopper_name_prefix}${"$"}{var.gcp_project_id}_api"
}

resource "google_api_gateway_api_config" "config" {
  count    = var.cloudhopper_api_gateway ? 1 : 0
  provider = google-beta
  api          = google_api_gateway_api.api[0].api_id
  project = var.gcp_project_id

  api_config_id = "v1"
  openapi_documents {
    document {
      path     = "openapi.json"
      contents = base64encode(local.openapi_description)
    }
  }
  lifecycle {
    create_before_destroy = true
  }
}

resource "google_api_gateway_gateway" "main" {
  count        = var.cloudhopper_api_gateway ? 1 : 0
  provider     = google-beta
  region       = var.gcp_region
  project = var.gcp_project_id

  api_config   = google_api_gateway_api_config.config[0].id
  gateway_id   = "${"$"}{var.cloudhopper_name_prefix}${"$"}{var.project_name}-${"$"}{var.environment}-gateway"

  depends_on   = [google_api_gateway_api_config.config]
}
</#if>
