<#include "storageQueueName.ftl">
<#if eventSource == "STORAGE">
<#assign fid = handlerInfo.functionId>
<#assign queueName = storageEventQueue(eventName)>
<#-- create is not claimed: the container lives in the functions' storage account, which this
     configuration creates, so it is always created here -->
# Blob container "${eventName}" in the functions' storage account.
resource "azurerm_storage_container" "${fid}_container" {
  name                  = "${eventName}"
  storage_account_id    = azurerm_storage_account.function_storage.id
  container_access_type = "private"
}

# Event Grid puts every "blob created" event of the container on this queue; the function
# "${fid}_event" reads it. After five failed deliveries an event moves to "${queueName}-poison".
resource "azurerm_storage_queue" "${fid}_storage_events" {
  name                 = "${queueName}"
  storage_account_id   = azurerm_storage_account.function_storage.id
}

resource "azurerm_storage_queue" "${fid}_storage_events_poison" {
  name                 = "${queueName}-poison"
  storage_account_id   = azurerm_storage_account.function_storage.id
}

# The queue trigger reads, deletes and moves the events with the identity of the function's app
resource "azurerm_role_assignment" "${fid}_storage_events" {
  for_each             = { queue = azurerm_storage_queue.${fid}_storage_events.id, poison = azurerm_storage_queue.${fid}_storage_events_poison.id }
  scope                = each.value
  role_definition_name = "Storage Queue Data Contributor"
  principal_id         = azurerm_linux_function_app.shared_function_app["${unit}"].identity[0].principal_id
  # sent with the request, so that a condition on the principal type of role assignments
  # (managed identities are service principals) can be checked
  principal_type       = "ServicePrincipal"
}

resource "azurerm_eventgrid_event_subscription" "${fid}_storage" {
  name  = "${fid?lower_case?replace("_", "-")}-storage"
  scope = azurerm_storage_account.function_storage.id

  included_event_types = ["Microsoft.Storage.BlobCreated"]
  subject_filter {
    subject_begins_with = "/blobServices/default/containers/${eventName}/"
  }

  storage_queue_endpoint {
    storage_account_id = azurerm_storage_account.function_storage.id
    queue_name         = azurerm_storage_queue.${fid}_storage_events.name
  }

  depends_on = [azurerm_storage_container.${fid}_container]
}
</#if>
