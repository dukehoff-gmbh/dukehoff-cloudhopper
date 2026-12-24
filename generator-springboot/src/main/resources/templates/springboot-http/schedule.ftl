<#-- unit: the deployment unit of the function (data model), "" for the default unit -->
package ${handlerInfo.handlerPackage};

import eu.cloudhopper.mc.provider.springboot.SpringBootRequestHandler;
import ${handlerInfo.handlerFullyQualifiedName};
import ${handlerInfo.inputTypeImport};
import ${handlerInfo.outputTypeImport};

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Auto-generated trigger endpoint for the scheduled function "${handlerInfo.functionId}"
 * (cron "${scheduleExpression?replace("*/", "*&#47;")}", ${scheduleTimezone}): POST /schedules/${handlerInfo.functionId} runs it once.
 * An external scheduler calls it, for example a Kubernetes CronJob or the cron trigger of a
 * platform that scales to zero. Switch all of these endpoints off with the property
 * cloudhopper.schedules.endpoint=false.
 */
@RestController
public class ${handlerInfo.handlerClassName}ScheduleController extends SpringBootRequestHandler<${handlerInfo.inputType}, ${handlerInfo.outputType}> {

    private final boolean enabled;

    // read at runtime, not with a condition: a native image evaluates conditions at build time
    public ${handlerInfo.handlerClassName}ScheduleController(@Value("${r"${cloudhopper.schedules.endpoint:true}"}") boolean enabled) {
        super(new ${handlerInfo.handlerClassName}(), "${handlerInfo.functionId}");
        this.enabled = enabled;
    }

    @PostMapping("/schedules/${handlerInfo.functionId}")
    public ResponseEntity<Void> trigger() {
        if (!enabled || !eu.cloudhopper.mc.provider.springboot.Endpoints.servesInternal()
                || !eu.cloudhopper.mc.provider.springboot.Identities.serves("${unit}")) {
            return eu.cloudhopper.mc.provider.springboot.Identities.notServed();
        }
        handle(null);
        return ResponseEntity.noContent().build();
    }
}
