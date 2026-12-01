#set($clientName = "")
#foreach($part in $artifactId.split("[^A-Za-z0-9_]"))
#if($part.length() > 0)
#set($clientName = "${clientName}${part.substring(0,1).toUpperCase()}${part.substring(1)}")
#end
#end
#set($clientName = "${clientName}Client")
package ${package};

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.cloudhopper.mc.smoke.CloudhopperSmokeTest;
import org.junit.jupiter.api.Test;

/**
 * A smoke test against the deployed application. ${clientName} is generated from the functions
 * (target/generated-test-sources/cloudhopper): one method per function, with its parameters and result type.
 * Run it with the profile of the target and the URL of the deployment:
 * mvn verify -Pknative,smoke -Dcloudhopper.smoke.url=http://...
 */
@CloudhopperSmokeTest
class HelloSmokeIT {

    @Test
    void sayHello(${clientName} client) {
        assertEquals("hello world", client.hello("world").assertOk().body());
    }
}
