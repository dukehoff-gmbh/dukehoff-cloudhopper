package eu.cloudhopper.mc.test.system.tests.generator.aws.terraform;

/*-
 * #%L
 * system-tests-generator-aws-terraform - a library from the "Cloudhopper" project.
 * 
 * Dukehoff GmbH designates this particular file as subject to the "Classpath"
 * exception as provided in the LICENSE-EXCEPTIONS file that accompanies this code.
 * %%
 * Copyright (C) 2024 - 2026 Dukehoff GmbH
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */


import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AwsGeneratedTerraformTest {

    private static final Path DEPLOYMENT = Path.of("target", "deployment", "aws-terraform");

    private static String read(String file) throws IOException {
        Path path = DEPLOYMENT.resolve(file);
        assertTrue(Files.isRegularFile(path), "missing " + path);
        return Files.readString(path);
    }

    @Test
    void aChangedCorsPolicyRedeploysTheApi() throws IOException {
        String api = read("api_api.tf");
        int deployment = api.indexOf("resource \"aws_apigatewayv2_deployment\" \"main_deployment\"");
        assertTrue(deployment >= 0, api);
        int end = api.indexOf("\n}\n", deployment);
        String trigger = api.substring(deployment, end);
        assertTrue(trigger.contains("jsonencode(var.cloudhopper_cors)"), trigger);
        assertFalse(api.contains("<#"), "unprocessed FreeMarker in api_api.tf");
    }

    @Test
    void theArtifactIsComparedWithItsHashInTheState() throws IOException {
        String shared = read("shared-resources_shared.tf");
        int object = shared.indexOf("resource \"aws_s3_object\" \"lambda_jar\"");
        assertTrue(object >= 0, shared);
        String block = shared.substring(object, shared.indexOf("\n}\n", object));
        assertTrue(block.contains("source_hash = filemd5("), block);
        assertFalse(block.matches("(?s).*\\n\\s*etag\\s*=.*"), block);
    }

    @Test
    void pushChannelsGetAWebSocketApiAndAConnectionFunction() throws IOException {
        String push = read("push.tf");
        assertFalse(push.contains("<#"), "unprocessed FreeMarker in push.tf");
        assertTrue(push.contains("protocol_type              = \"WEBSOCKET\""), push);
        assertTrue(push.contains("route_key = \"$connect\""), push);
        assertTrue(push.contains("route_key = \"$disconnect\""), push);
        assertTrue(push.contains("PushConnectionHandler::handleRequest"), push);
        // the PUSH function of channel "tck" is reported to, and may be invoked by the connection function
        assertTrue(push.contains("\"tck\" = [local.cloudhopper_push_target_pushpresence]"), push);
        assertTrue(read("pushpresence_event_pushevent.tf").contains("cloudhopper_push_target_pushpresence ="));
        // the identity of the sending functions may post to the connections
        assertTrue(push.contains("resource \"aws_iam_role_policy\" \"cloudhopper_push_tck-shared\""), push);
        assertTrue(push.contains("execute-api:ManageConnections"), push);

        String watch = read("pushwatch_function.tf");
        assertTrue(watch.contains("CLOUDHOPPER_PUSH_URL      = aws_apigatewayv2_stage.cloudhopper_push.invoke_url"), watch);
        assertTrue(watch.contains("\"cloudhopper.push.key\" = aws_secretsmanager_secret.cloudhopper_push_key.arn"), watch);
        // functions without @Push get no push settings
        assertFalse(read("queuemessage_function.tf").contains("CLOUDHOPPER_PUSH"));
    }
}
