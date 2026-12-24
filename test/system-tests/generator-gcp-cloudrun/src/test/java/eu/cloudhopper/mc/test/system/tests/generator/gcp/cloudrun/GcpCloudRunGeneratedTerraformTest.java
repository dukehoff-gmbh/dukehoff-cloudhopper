package eu.cloudhopper.mc.test.system.tests.generator.gcp.cloudrun;


/*-
 * #%L
 * system-tests-generator-gcp-cloudrun - a library from the "Cloudhopper" project.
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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class GcpCloudRunGeneratedTerraformTest {

    private static final Path DEPLOYMENT = Path.of("target", "deployment", "gcp-cloudrun");

    private static String read(String file) throws IOException {
        Path path = DEPLOYMENT.resolve(file);
        assertTrue(Files.isRegularFile(path), "missing " + path);
        return Files.readString(path);
    }

    @Test
    void oneServicePerIdentityRunsTheApplication() throws IOException {
        String services = read("services.tf");
        assertTrue(services.contains("resource \"google_cloud_run_v2_service\" \"cloudhopper\""), services);
        assertTrue(services.contains("image = var.image"), services);
        assertTrue(services.contains("--cloudhopper.schedules.in-process=false"), services);
        assertTrue(services.contains("CLOUDHOPPER_INTERNAL_ISSUER    = \"https://accounts.google.com\""), services);
        // a function without an identity is an identity of its own
        assertTrue(services.contains("\"ping\" = \"ping\""), services);
        assertTrue(services.contains("\"ping\" = google_service_account.identity_ping.email"), services);
    }

    @Test
    void theApplicationComesFromTheSpringBootTemplates() throws IOException {
        String dockerfile = read("shared-resources_dockerfile..dockerfile");
        assertTrue(dockerfile.matches("(?s).*target/system-tests-generator-gcp-cloudrun-[^ /]+-cloudrun\\.jar app\\.jar.*"), dockerfile);
        assertTrue(read("queuemessage_event_eventRoute.properties").contains("path=/events/queuemessage"));
    }

    @Test
    void theTriggersCallTheEndpointsOfTheServices() throws IOException {
        String schedule = read("scheduled_schedule_cloudScheduler.tf");
        assertTrue(schedule.contains("/schedules/scheduled\""), schedule);
        String queue = read("queuemessage_event_queue.tf");
        assertTrue(queue.contains("path    = \"/events/queuemessage\""), queue);
        assertFalse(queue.contains("cloudfunctions2"), queue);
        String storage = read("storageupload_event_storage.tf");
        assertTrue(storage.contains("path    = \"/events/storageupload\""), storage);
    }

    @Test
    void noCloudFunctionAndNoGateway() throws IOException {
        try (Stream<Path> files = Files.list(DEPLOYMENT)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".tf")).toList()) {
                String text = Files.readString(file);
                assertFalse(text.contains("google_cloudfunctions2_function"), file.toString());
                assertFalse(text.contains("google_api_gateway"), file.toString());
                assertFalse(text.contains("<#"), "unprocessed FreeMarker in " + file);
            }
        }
    }

    @Test
    void theDocumentationIsCopied() throws IOException {
        assertTrue(read("README.md").contains("Google Cloud Run"));
        assertTrue(read("main.tf.disabled").contains("provider \"google\""));
    }
}
