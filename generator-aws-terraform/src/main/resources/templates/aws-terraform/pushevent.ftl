<#-- SnapStart exists only for the Java runtime, not for a native image (-Aruntime=native) -->
<#assign snapStart = (runtime!"jvm") != "native" && (handlerInfo.extensionsMap["x-aws-snapstart"]!"") == "PublishedVersions">
<#-- @Function(minInstances) keeps instances of the published version provisioned -->
<#assign aliased = snapStart || handlerInfo.minInstances gt 0>
<#if eventSource == "PUSH">
# @EventTrigger(source = PUSH, name = "${eventName}"): the push connection function (push.tf)
# invokes this function with the connects and disconnects of the channel
locals {
  cloudhopper_push_target_${handlerInfo.functionId} = <#if aliased>aws_lambda_alias.${handlerInfo.functionId}_live.arn<#else>aws_lambda_function.${handlerInfo.functionId}.arn</#if>
}
</#if>
