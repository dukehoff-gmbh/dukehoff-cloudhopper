<#-- unit: the deployment unit of the function (data model), "" for the default unit -->
package ${handlerInfo.handlerPackage};

import eu.cloudhopper.mc.provider.springboot.SpringBootRequestHandler;
import ${handlerInfo.handlerFullyQualifiedName};
import ${handlerInfo.inputTypeImport};
import ${handlerInfo.outputTypeImport};

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

<#assign noInput = handlerInfo.inputType == "Void" || handlerInfo.inputType == "java.lang.Void" || handlerInfo.inputType == "void">
/**
 * Auto-generated direct invocation endpoint for the function "${handlerInfo.functionId}":
 * GET or POST /functions/${handlerInfo.functionId}<#if !noInput> with the input as JSON body</#if>.
 * Every function gets one, like the HTTP route on Azure or the function URL on GCP. Switch all of
 * them off with the property cloudhopper.functions.direct-endpoint=false.
 */
@RestController
public class ${handlerInfo.handlerClassName}FunctionController extends SpringBootRequestHandler<${handlerInfo.inputType}, ${handlerInfo.outputType}> {

    private final boolean enabled;

    // read at runtime, not with a condition: a native image evaluates conditions at build time
    public ${handlerInfo.handlerClassName}FunctionController(@Value("${r"${cloudhopper.functions.direct-endpoint:true}"}") boolean enabled) {
        super(new ${handlerInfo.handlerClassName}(), "${handlerInfo.functionId}");
        this.enabled = enabled;
    }

    @Override
    public String identity() {
        return "${unit}";
    }

    @RequestMapping(path = "/functions/${handlerInfo.functionId}", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<?> invoke(<#if !noInput>@RequestBody(required = false) ${handlerInfo.inputType} input</#if>) {
        if (!enabled || !eu.cloudhopper.mc.provider.springboot.Endpoints.servesInternal()
                || !eu.cloudhopper.mc.provider.springboot.Identities.serves("${unit}")) {
            return eu.cloudhopper.mc.provider.springboot.Identities.notServed();
        }
        return handle(<#if noInput>null<#else>input</#if>);
    }
}
