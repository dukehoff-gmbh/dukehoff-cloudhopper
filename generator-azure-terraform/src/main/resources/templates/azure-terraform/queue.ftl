<#-- create is not claimed: the queue lives in the functions' storage account, which this
     configuration creates, so it is always created here -->
<#if eventSource == "QUEUE">
# Storage queue "${eventName}" in the functions' storage account (connection CloudhopperStorage).
# Messages must be Base64-encoded; after five failed deliveries they move to "${eventName}-poison".
resource "azurerm_storage_queue" "${handlerInfo.functionId}_queue" {
  name                 = "${eventName}"
  storage_account_id   = azurerm_storage_account.function_storage.id
}

# The queue a message moves to after five failed deliveries; created here, as the host could
# not create it with the permissions below
resource "azurerm_storage_queue" "${handlerInfo.functionId}_poison" {
  name                 = "${eventName}-poison"
  storage_account_id   = azurerm_storage_account.function_storage.id
}

# The queue trigger reads, deletes and moves messages with the identity of the function's app
resource "azurerm_role_assignment" "${handlerInfo.functionId}_queue" {
  for_each             = { queue = azurerm_storage_queue.${handlerInfo.functionId}_queue.id, poison = azurerm_storage_queue.${handlerInfo.functionId}_poison.id }
  scope                = each.value
  role_definition_name = "Storage Queue Data Contributor"
  principal_id         = azurerm_linux_function_app.shared_function_app["${unit}"].identity[0].principal_id
  # sent with the request, so that a condition on the principal type of role assignments
  # (managed identities are service principals) can be checked
  principal_type       = "ServicePrincipal"
}
</#if>
