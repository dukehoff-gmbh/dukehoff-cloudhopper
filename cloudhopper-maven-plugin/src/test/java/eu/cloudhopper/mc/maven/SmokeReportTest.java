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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
                """), "abc", null, false, Instant.parse("2026-12-01T10:00:00Z"));
        assertEquals(List.of("cleanup:not tested", "createorder:passed", "getorder:failed"),
                report.path("functions").valueStream()
                        .map(f -> f.path("id").asText() + ":" + f.path("result").asText()).toList());
        assertEquals("http://shop", report.path("url").asText());
        assertEquals(2, report.path("functionsTested").asInt());
        assertEquals(1, report.path("testsFailed").asInt());
        assertFalse(report.path("passed").asBoolean());
        assertEquals(List.of("cleanup"), SmokeReport.notTested(report));
        String md = SmokeReport.markdown(report);
        assertTrue(md.contains("2 of 3 functions tested by 2 test(s): 1 passed, 1 failed, 0 aborted."), md);
        assertTrue(md.contains("| getorder | failed | `OrderIT.create`<br>`OrderIT.missing` | "
                + "`GET /orders/1 → 200`<br>`GET /orders/x → 404` |"), md);
        assertTrue(md.contains("commit `abc`"), md);
    }

    @Test
    void untestedFunctionsDoNotFailTheReport() throws Exception {
        JsonNode report = SmokeReport.report(json(MANIFEST), json("{ \"tests\": [] }"), null, null, false, Instant.now());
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

    private static final String TWO_FUNCTIONS = """
            { "project": "com.example.shop", "projectVersion": "1.4.0", "frameworkVersion": "1.15.0",
              "target": "knative", "functions": [ { "id": "createorder" }, { "id": "getorder" } ] }
            """;

    private static final String ONE_TESTED = """
            { "url": "http://shop", "tests": [
              { "test": "OrderIT.create", "result": "passed", "calls": [
                { "function": "createorder", "request": "POST /orders", "status": 201 } ] } ] }
            """;

    private static final Instant TIME = Instant.parse("2026-12-20T10:00:00Z");
    private static final String RUN = "https://github.com/example/shop/actions/runs/42";

    private static List<String> results(JsonNode report) {
        return report.path("functions").valueStream().map(f -> f.path("id").asText() + ":" + f.path("result").asText())
                .toList();
    }

    @Test
    void aGapIsReportedAndFailsOnlyWithRequireAll() throws Exception {
        JsonNode lenient = SmokeReport.report(json(TWO_FUNCTIONS), json(ONE_TESTED), null, null, false, TIME);
        assertTrue(lenient.path("passed").asBoolean());
        assertEquals(List.of("getorder"), SmokeReport.notTested(lenient));
        String md = SmokeReport.markdown(lenient);
        assertTrue(md.contains("`cloudhopper.smoke.requireAll` is off"), md);
        assertTrue(md.contains("### Not tested\n\n- `getorder`\n"), md);

        JsonNode strict = SmokeReport.report(json(TWO_FUNCTIONS), json(ONE_TESTED), null, null, true, TIME);
        assertFalse(strict.path("passed").asBoolean());
        assertTrue(strict.path("requireAll").asBoolean());
        assertEquals("1 of 2 function(s) not tested: getorder", SmokeReport.incomplete(strict));
        assertTrue(SmokeReport.markdown(strict).contains("**Incomplete, `cloudhopper.smoke.requireAll` fails the run"));
    }

    @Test
    void aTestAbortedByAnAssumptionDoesNotTestItsFunctions() throws Exception {
        JsonNode report = SmokeReport.report(json(TWO_FUNCTIONS), json("""
                { "tests": [
                  { "test": "OrderIT.create", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 } ] },
                  { "test": "OrderIT.read", "result": "aborted", "message": "Assumption failed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 },
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] } ] }
                """), null, null, false, TIME);
        assertEquals(List.of("createorder:passed", "getorder:not tested"), results(report));
        assertEquals(List.of("OrderIT.read"), report.path("functions").get(1).path("tests").valueStream()
                .map(JsonNode::asText).toList());
        assertEquals(1, report.path("functionsTested").asInt());
        assertEquals(2, report.path("tests").asInt());
        assertEquals(1, report.path("testsAborted").asInt());
        assertTrue(SmokeReport.markdown(report).contains("1 passed, 0 failed, 1 aborted"));
    }

    @Test
    void onlyAbortedTestsAreNoEvidence() throws Exception {
        JsonNode report = SmokeReport.report(json(TWO_FUNCTIONS), json("""
                { "tests": [
                  { "test": "OrderIT.all", "result": "aborted", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 },
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] } ] }
                """), null, null, true, TIME);
        assertEquals(List.of("createorder:not tested", "getorder:not tested"), results(report));
        assertEquals("no smoke test passed", SmokeReport.incomplete(report));
        assertFalse(report.path("passed").asBoolean());
    }

    @Test
    void callsOutsideATestDoNotTestAFunction() throws Exception {
        JsonNode report = SmokeReport.report(json(TWO_FUNCTIONS), json("""
                { "tests": [
                  { "test": "(outside a test)", "result": "passed", "calls": [
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] },
                  { "test": "OrderIT.create", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 } ] } ] }
                """), null, null, false, TIME);
        assertEquals(List.of("createorder:passed", "getorder:not tested"), results(report));
        assertEquals(1, report.path("tests").asInt());
    }

    @Test
    void anEmptyManifestFailsWithRequireAll() throws Exception {
        JsonNode report = SmokeReport.report(json("{ \"target\": \"knative\", \"functions\": [] }"), json(ONE_TESTED),
                null, null, true, TIME);
        assertEquals("the manifest has no functions", SmokeReport.incomplete(report));
        assertFalse(report.path("passed").asBoolean());
        assertTrue(SmokeReport.report(json(TWO_FUNCTIONS), json("""
                { "tests": [
                  { "test": "OrderIT.create", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 },
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] } ] }
                """), null, null, true, TIME).path("passed").asBoolean());
    }

    @Test
    void theRunIsTheGitHubActionsRun() {
        assertEquals(RUN, SmokeReportMojo.run(Map.of("GITHUB_SERVER_URL", "https://github.com",
                "GITHUB_REPOSITORY", "example/shop", "GITHUB_RUN_ID", "42")::get));
        assertNull(SmokeReportMojo.run(Map.of("GITHUB_SERVER_URL", "https://github.com")::get));
    }

    /** The example reports of the docs: generated here, so they stay what the plugin writes. */
    private static Map<String, JsonNode> examples() throws Exception {
        String failed = """
                { "url": "http://shop", "tests": [
                  { "test": "OrderIT.create", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 } ] },
                  { "test": "OrderIT.read", "result": "failed", "message": "expected a 2xx status", "calls": [
                    { "function": "getorder", "request": "GET /orders/x", "status": 404 } ] } ] }
                """;
        String complete = """
                { "url": "http://shop", "tests": [
                  { "test": "OrderIT.createAndRead", "result": "passed", "calls": [
                    { "function": "createorder", "request": "POST /orders", "status": 201 },
                    { "function": "getorder", "request": "GET /orders/1", "status": 200 } ] } ] }
                """;
        String commit = "0123456789abcdef0123456789abcdef01234567";
        return Map.of(
                "complete", SmokeReport.report(json(TWO_FUNCTIONS), json(complete), commit, RUN, true, TIME),
                "incomplete", SmokeReport.report(json(TWO_FUNCTIONS), json(ONE_TESTED), commit, RUN, true, TIME),
                "failed", SmokeReport.report(json(TWO_FUNCTIONS), json(failed), commit, RUN, false, TIME));
    }

    private static final Path SCHEMAS = Path.of("../docs/static/schemas");

    @Test
    void reportsMatchTheSchemaAndTheExamplesOfTheDocs() throws Exception {
        JsonNode schemaJson = SmokeReport.readJson(SCHEMAS.resolve("smoke-test-report.schema.json"));
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schemaJson);
        List<JsonNode> reports = new ArrayList<>(examples().values());
        reports.add(SmokeReport.report(json(MANIFEST), json("{ \"tests\": [] }"), null, null, false, TIME));
        for (JsonNode report : reports) {
            Set<ValidationMessage> errors = schema.validate(report);
            assertTrue(errors.isEmpty(), errors + " in " + report);
            report.fieldNames().forEachRemaining(field -> assertTrue(schemaJson.path("properties").has(field),
                    "not in the schema: " + field));
        }
        for (Map.Entry<String, JsonNode> example : examples().entrySet()) {
            Path file = SCHEMAS.resolve("examples/smoke-test-report-" + example.getKey() + ".json");
            String expected = SmokeReport.MAPPER.writeValueAsString(example.getValue()) + "\n";
            if (Boolean.getBoolean("cloudhopper.updateExamples")) {
                Files.writeString(file, expected);
            }
            assertEquals(expected, Files.readString(file),
                    file + " is out of date: run this test with -Dcloudhopper.updateExamples=true");
        }
    }
}
