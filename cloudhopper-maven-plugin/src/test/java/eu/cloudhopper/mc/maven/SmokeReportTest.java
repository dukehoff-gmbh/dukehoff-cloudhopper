/*-
 * #%L
 * cloudhopper-maven-plugin - a library from the "Cloudhopper" project.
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
package eu.cloudhopper.mc.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeReportTest {

    private static final String MANIFEST = """
            { "manifestVersion": 1, "project": "com.example.shop", "projectVersion": "1.4.0",
              "frameworkVersion": "1.14.0", "target": "knative",
              "functions": [ { "id": "cleanup" }, { "id": "createorder" }, { "id": "getorder" } ] }
            """;

    @TempDir
    Path dir;

    private static JsonNode json(String text) throws Exception {
        return SmokeReport.MAPPER.readTree(text);
    }

    @Test
    void aFunctionFailsWhenATestThatCalledItFailed() throws Exception {
        JsonNode report = SmokeReport.report(json(MANIFEST), json("""
                { "url": "http://shop", "tests": [
                  { "test": "OrderIT.create", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 },
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] },
                  { "test": "OrderIT.missing", "result": "failed", "message": "expected a 2xx status", "calls": [
                    { "function": "getorder", "request": "GET /orders/x", "status": 404 } ] } ] }
                """), "abc", Instant.parse("2026-12-01T10:00:00Z"));
        assertEquals(List.of("cleanup:not tested", "createorder:passed", "getorder:failed"),
                report.path("functions").valueStream()
                        .map(f -> f.path("id").asText() + ":" + f.path("result").asText()).toList());
        assertEquals("http://shop", report.path("url").asText());
        assertEquals(2, report.path("functionsTested").asInt());
        assertEquals(1, report.path("testsFailed").asInt());
        assertFalse(report.path("passed").asBoolean());
        assertEquals(List.of("cleanup"), SmokeReport.notTested(report));
        String md = SmokeReport.markdown(report);
        assertTrue(md.contains("2 of 3 functions tested by 2 test(s), 1 test(s) failed"), md);
        assertTrue(md.contains("| getorder | failed | `OrderIT.create`<br>`OrderIT.missing` | "
                + "`GET /orders/1 → 200`<br>`GET /orders/x → 404` |"), md);
        assertTrue(md.contains("commit `abc`"), md);
    }

    @Test
    void untestedFunctionsDoNotFailTheReport() throws Exception {
        JsonNode report = SmokeReport.report(json(MANIFEST), json("{ \"tests\": [] }"), null, Instant.now());
        assertTrue(report.path("passed").asBoolean());
        assertEquals(3, SmokeReport.notTested(report).size());
        assertFalse(report.has("commit"));
    }

    @Test
    void findsTheManifestOfTheBuild() throws Exception {
        Path knative = Files.createDirectories(dir.resolve("deployment/knative"));
        Files.writeString(knative.resolve(SmokeReport.MANIFEST), MANIFEST);
        assertEquals(knative.resolve(SmokeReport.MANIFEST), SmokeReport.findManifest(dir, null));

        Files.writeString(Files.createDirectories(dir.resolve("deployment/aws-terraform")).resolve(SmokeReport.MANIFEST), MANIFEST);
        MojoExecutionException several = assertThrows(MojoExecutionException.class, () -> SmokeReport.findManifest(dir, null));
        assertTrue(several.getMessage().contains("aws-terraform, knative"), several.getMessage());
        assertEquals(knative.resolve(SmokeReport.MANIFEST), SmokeReport.findManifest(dir, "knative"));
        assertThrows(MojoExecutionException.class, () -> SmokeReport.findManifest(dir, "gcp-terraform"));
    }

    @Test
    void noManifestTellsToBuildFirst() {
        MojoExecutionException e = assertThrows(MojoExecutionException.class, () -> SmokeReport.findManifest(dir, null));
        assertTrue(e.getMessage().contains("build the project"), e.getMessage());
    }
}
