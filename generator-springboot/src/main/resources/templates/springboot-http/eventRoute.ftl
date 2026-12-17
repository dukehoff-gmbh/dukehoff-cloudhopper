<#-- Where the generated service accepts this function's events; read by tools such as the TCK binding -->
function=${handlerInfo.functionId}
source=${eventSource}
name=${eventName}
<#-- push events come from the application's own WebSocket endpoint, not over HTTP -->
<#if eventSource != "PUSH">
path=/events/${handlerInfo.functionId}
</#if>
