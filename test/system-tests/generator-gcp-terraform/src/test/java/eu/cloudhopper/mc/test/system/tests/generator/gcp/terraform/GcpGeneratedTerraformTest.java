package eu.cloudhopper.mc.test.system.tests.generator.gcp.terraform;

/*-
 * #%L
 * system-tests-generator-gcp-terraform - a library from the "Cloudhopper" project.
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GcpGeneratedTerraformTest {

    private static final Path ROUTES = Path.of("target", "deployment", "gcp-terraform", "api-routes");

    private static String read(String file) throws IOException {
        Path path = ROUTES.resolve(file);
        assertTrue(Files.isRegularFile(path), "missing " + path);
        return Files.readString(path);
    }

    @Test
    void theArchiveNameChangesWithItsContent() throws IOException {
        // the functions reference the archive by name: a rebuilt archive with the same version
        // must be a new object, or Cloud Functions keeps the old code
        Path path = ROUTES.getParent().resolve("shared-resources_shared.tf");
        assertTrue(Files.isRegularFile(path), "missing " + path);
        String shared = Files.readString(path);
        assertTrue(shared.contains("-gcp-${filemd5(local.cloudhopper_archive_file)}.zip\""), shared);
        assertTrue(shared.contains("create_before_destroy = true"), shared);
    }

    @Test
    void theGatewayWaitsAsLongAsTheFunctionsTimeout() throws IOException {
        String slow = read("slowhttp_api_apiIntegration.json");
        assertTrue(slow.contains("\"deadline\": 60"), slow);
        // the default timeout of a function without one
        String ping = read("ping_api_apiIntegration.json");
        assertTrue(ping.contains("\"deadline\": 30"), ping);
    }

    @Test
    void anOperationWithoutOperationIdGetsTheFunctionId() throws IOException {
        // API Gateway refuses an API config whose operations share an ID, also an empty one
        String ping = read("ping_api_apiIntegration.json");
        assertTrue(ping.contains("\"operationId\": \"ping\""), ping);
        String status = read("httpstatus_api_apiIntegration.json");
        assertTrue(status.contains("\"operationId\": \"httpstatus\""), status);
    }

    @Test
    void theApiFunctionIsPublicOnItsCloudRunService() throws IOException {
        // a 2nd gen function is a Cloud Run service: Cloud Run checks roles/run.invoker there,
        // roles/cloudfunctions.invoker on the function does not let anyone call it
        Path path = Path.of("target", "deployment", "gcp-terraform", "ping_api_apiRegistration.tf");
        String api = Files.readString(path);
        assertTrue(api.contains("resource \"google_cloud_run_v2_service_iam_member\" \"ping_api_invoker\""), api);
        assertTrue(api.contains("name     = google_cloudfunctions2_function.ping_api.service_config[0].service"), api);
        assertTrue(api.contains("role   = \"roles/run.invoker\"\n  member = \"allUsers\""), api);
        assertTrue(!api.contains("google_cloudfunctions2_function_iam_member"), api);
    }

    @Test
    void theApiGatewayCanBeSwitchedOff() throws IOException {
        // a front proxy such as Firebase Hosting calls the API functions directly
        Path gateway = ROUTES.getParent().resolve("api_api.tf");
        String api = Files.readString(gateway);
        // the API, its config, the gateway and the debug copy of the OpenAPI description
        assertEquals(4, api.split("count +\\Q= var.cloudhopper_api_gateway ? 1 : 0\\E", -1).length - 1, api);
        String ping = Files.readString(ROUTES.getParent().resolve("ping_api_apiRegistration.tf"));
        assertTrue(ping.contains("value = var.cloudhopper_api_gateway ? \"https://${google_api_gateway_gateway.main[0].default_hostname}/pingpong\""
                + " : \"${google_cloudfunctions2_function.ping_api.url}/pingpong\""), ping);
    }

    @Test
    void aProxyFindsTheFunctionOfARoute() throws IOException {
        String ping = Files.readString(ROUTES.getParent().resolve("ping_api_apiRegistration.tf"));
        assertTrue(ping.contains("output \"ping_function_name\" {\n  value = google_cloudfunctions2_function.ping_api.name\n}"), ping);
        String shared = Files.readString(ROUTES.getParent().resolve("shared-resources_shared.tf"));
        assertTrue(shared.contains("output \"region\" {\n  value = var.gcp_region\n}"), shared);
    }

    @Test
    void aPureHttpFunctionIsDeployedOnlyBehindItsRoute() throws IOException {
        String ping = Files.readString(ROUTES.getParent().resolve("ping_function.tf"));
        assertFalse(ping.contains("resource \"google_cloudfunctions2_function\""), ping);
        assertFalse(ping.contains("ping_invoker"), ping);
        assertTrue(ping.contains("output \"ping_direct_url\" {\n  value = google_cloudfunctions2_function.ping_api.service_config[0].uri\n}"), ping);
        assertTrue(ping.contains("google_cloudfunctions2_function.ping_api.service_config[0].min_instance_count"), ping);
        // a scheduled function keeps its own deployment, which Cloud Scheduler calls
        String scheduled = Files.readString(ROUTES.getParent().resolve("scheduled_function.tf"));
        assertTrue(scheduled.contains("resource \"google_cloudfunctions2_function\" \"scheduled\""), scheduled);
        assertTrue(scheduled.contains("google_cloudfunctions2_function.scheduled.service_config[0].uri"), scheduled);
    }

    @Test
    void theConcurrencyOfAFunctionComesFromTheDeployment() throws IOException {
        String ping = Files.readString(ROUTES.getParent().resolve("ping_function.tf"));
        assertTrue(ping.contains("cloudhopper_function_ping_concurrency = lookup(var.cloudhopper_concurrency_by_function, \"ping\", var.cloudhopper_concurrency)"), ping);
        assertTrue(ping.contains("local.cloudhopper_function_ping_concurrency > 1 ? \"1\" : null"), ping);
        String api = Files.readString(ROUTES.getParent().resolve("ping_api_apiRegistration.tf"));
        assertTrue(api.contains("max_instance_request_concurrency = local.cloudhopper_function_ping_concurrency"), api);
        assertTrue(api.contains("available_cpu                    = local.cloudhopper_function_ping_cpu"), api);
        String shared = Files.readString(ROUTES.getParent().resolve("shared-resources_shared.tf"));
        assertTrue(shared.contains("variable \"cloudhopper_concurrency_by_function\""), shared);
    }
}
