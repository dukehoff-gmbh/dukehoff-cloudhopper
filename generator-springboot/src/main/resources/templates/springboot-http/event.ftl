<#-- unit: the deployment unit of the function (data model), "" for the default unit -->
package ${packageName};

import eu.cloudhopper.mc.provider.springboot.SpringBootEventHandler;
import ${handlerInfo.handlerFullyQualifiedName};
import ${handlerInfo.inputTypeImport};
import ${handlerInfo.outputTypeImport};

import tools.jackson.core.type.TypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Auto-generated Spring Boot endpoint for the event-triggered function "${handlerInfo.functionId}"
<#if eventSource == "PUSH">
 * (push channel "${eventName}"): called when a browser connects to the channel or disconnects. The
 * application's WebSocket endpoint reports these events; where a push gateway holds the
 * connections (gcp-cloudrun), it reports them to POST /events/${handlerInfo.functionId}, which
 * answers only when the callers are checked (cloudhopper.internal.issuer).
<#else>
 * (${eventSource?lower_case} "${eventName}"): POST the event data to /events/${handlerInfo.functionId}.
</#if>
<#if eventSource == "QUEUE">
 * With spring-boot-starter-kafka on the classpath and cloudhopper.events.broker=kafka, the function also
 * consumes the Kafka topic "${eventName}".
</#if>
 */
@RestController
public class ${handlerInfo.handlerClassName}EventController extends SpringBootEventHandler<${handlerInfo.inputType}, ${handlerInfo.outputType}> {

    public ${handlerInfo.handlerClassName}EventController() {
        super(new ${handlerInfo.handlerClassName}(), new TypeReference<${handlerInfo.inputType}>() {},
                "${handlerInfo.functionId}", eu.cloudhopper.mc.annotations.EventSource.${eventSource}, "${eventName}");
    }

    @Override
    public String identity() {
        return "${unit}";
    }

    @PostMapping("/events/${handlerInfo.functionId}")
    public ResponseEntity<Void> onEvent(
            @RequestBody(required = false) String body,
            @RequestHeader HttpHeaders headers) throws java.io.IOException {
        if (!eu.cloudhopper.mc.provider.springboot.Identities.serves("${unit}")<#if eventSource == "PUSH">
                // only a push gateway reports connects, and only a checked one
                || !eu.cloudhopper.mc.runtime.InternalCalls.checked()</#if>) {
            return eu.cloudhopper.mc.provider.springboot.Identities.notServed();
        }
        return handleEvent(body, headers.toSingleValueMap(), "${eventName}");
    }
}
