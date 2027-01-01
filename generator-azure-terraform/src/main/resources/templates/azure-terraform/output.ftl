output "${handlerInfo.functionId}_url" {
  value = "https://${"$"}{azurerm_linux_function_app.shared_function_app["${unit}"].default_hostname}/api${path}"
}

# the function app and the function in it that answer the route, for a front proxy such as
# API Management
output "${handlerInfo.functionId}_function_app_name" {
  value = azurerm_linux_function_app.shared_function_app["${unit}"].name
}

output "${handlerInfo.functionId}_function_name" {
  value = "${handlerInfo.functionId}_api"
}
