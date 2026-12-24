<#-- unit: the deployment unit of the function (data model), "" for the default unit -->
package ${handlerInfo.handlerPackage};

import eu.cloudhopper.mc.provider.springboot.SpringBootRequestHandler;
import ${handlerInfo.handlerFullyQualifiedName};
import ${handlerInfo.inputTypeImport};
import ${handlerInfo.outputTypeImport};

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

<#-- Spring cron expressions start with a seconds field; a Unix cron expression has five fields -->
<#assign cronParts = scheduleExpression?trim?split("\\s+", "r")>
<#if cronParts?size == 5>
<#assign springCron = "0 " + cronParts?join(" ")>
<#else>
<#assign springCron = cronParts?join(" ")>
</#if>
/**
 * Auto-generated in-process schedule for the function "${handlerInfo.functionId}":
 * runs it on the cron expression "${scheduleExpression?replace("*/", "*&#47;")}" in the time zone ${scheduleTimezone}.
 * Every running instance fires on its own, so when the service runs with several replicas or
 * scales to zero, set cloudhopper.schedules.in-process=false and call
 * POST /schedules/${handlerInfo.functionId} from an external scheduler instead.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ${handlerInfo.handlerClassName}ScheduledJob extends SpringBootRequestHandler<${handlerInfo.inputType}, ${handlerInfo.outputType}> {

    private final boolean enabled;

    // read at runtime, not with a condition: a native image evaluates conditions at build time
    public ${handlerInfo.handlerClassName}ScheduledJob(@Value("${r"${cloudhopper.schedules.in-process:true}"}") boolean enabled) {
        super(new ${handlerInfo.handlerClassName}(), "${handlerInfo.functionId}");
        this.enabled = enabled;
        if (enabled) {
            LoggerFactory.getLogger(getClass()).info("Cloudhopper schedule ${handlerInfo.functionId}: cron ${springCron} in time zone ${scheduleTimezone}");
        }
    }

    @Scheduled(cron = "${springCron}", zone = "${scheduleTimezone}")
    public void run() {
        if (!enabled) {
            return; // cloudhopper.schedules.in-process=false: an external scheduler calls the function
        }
        if (!eu.cloudhopper.mc.provider.springboot.Identities.serves("${unit}")) {
            return; // another unit runs this function's schedule
        }
        handle(null);
    }
}
