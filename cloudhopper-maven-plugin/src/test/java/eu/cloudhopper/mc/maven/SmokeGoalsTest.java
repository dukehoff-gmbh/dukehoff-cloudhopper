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
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeGoalsTest {

    private static final String MANIFEST = """
            {
              "manifestVersion": 1,
              "project": "com.example.shop",
              "projectVersion": "1.4.0",
              "frameworkVersion": "1.14.0",
              "target": "knative",
              "functions": [
                { "id": "cleanup",
                  "triggers": [ { "type": "schedule", "expression": "0 3 * * *" } ] },
                { "id": "createorder",
                  "triggers": [ { "type": "http", "method": "POST", "path": "/orders" } ] },
                { "id": "getorder",
                  "triggers": [ { "type": "http", "method": "GET", "path": "/orders/{id}" } ] },
                { "id": "onupload",
                  "triggers": [ { "type": "event", "source": "storage", "name": "invoices" } ] }
              ]
            }
            """;

    @TempDir
    Path dir;

    private HttpServer server;
    private String url;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String answer = exchange.getRequestMethod() + " " + path + (query == null ? "" : "?" + query) + " "
                    + exchange.getRequestHeaders().getFirst("Content-Type") + " " + body;
            int status = path.startsWith("/orders/42") ? 200 : path.equals("/orders") ? 201
                    : path.startsWith("/schedules/") ? 204 : path.equals("/broken") ? 500 : 404;
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
            if (status != 204) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static JsonNode json(String text) throws Exception {
        return Smoke.MAPPER.readTree(text);
    }

    private Smoke.Result run(String c) throws Exception {
        return Smoke.run(http, url, json(c), Duration.ofSeconds(5), Duration.ZERO);
    }

    @Test
    void theInitialCasesCoverEveryTriggerAndAreDisabled() throws Exception {
        JsonNode cases = Smoke.initialCases(json(MANIFEST));
        assertEquals(json("""
                [
                  { "function": "cleanup", "enabled": false, "method": "POST", "path": "/schedules/cleanup",
                    "query": {}, "headers": {} },
                  { "function": "createorder", "enabled": false, "method": "POST", "path": "/orders",
                    "query": {}, "headers": {}, "body": {} },
                  { "function": "getorder", "enabled": false, "method": "GET", "path": "/orders/{id}",
                    "query": {}, "headers": {} },
                  { "function": "onupload", "enabled": false, "method": "POST", "path": "/events/onupload",
                    "query": {}, "headers": {}, "body": { "bucket": "invoices", "key": "smoke-test.txt", "size": 0 } }
                ]
                """), cases);
    }

    @Test
    void aCaseSendsMethodPathQueryHeadersAndBody() throws Exception {
        Smoke.Result result = run("""
                { "function": "createOrder", "method": "POST", "path": "/orders", "query": { "dry run": "a&b" },
                  "headers": { "X-Test": "1" }, "body": { "item": "book" }, "status": 201,
                  "contains": "POST /orders?dry+run=a%26b application/json {\\"item\\":\\"book\\"}" }
                """);
        assertEquals(Smoke.PASSED, result.outcome(), result.message());
        assertEquals(201, result.status());
    }

    @Test
    void withoutAnExpectedStatusAny2xxPasses() throws Exception {
        assertEquals(Smoke.PASSED, run("{ \"function\": \"Cleanup\", \"method\": \"POST\", \"path\": \"/schedules/Cleanup\" }").outcome());
        Smoke.Result notFound = run("{ \"function\": \"getOrder\", \"method\": \"GET\", \"path\": \"/missing\" }");
        assertEquals(Smoke.FAILED, notFound.outcome());
        assertTrue(notFound.message().startsWith("status 404, expected 2xx"), notFound.message());
        Smoke.Result broken = run("{ \"function\": \"getOrder\", \"path\": \"/broken\", \"status\": 200 }");
        assertTrue(broken.message().startsWith("status 500, expected 200"), broken.message());
    }

    @Test
    void aMissingTextIsAFailure() throws Exception {
        Smoke.Result result = run("{ \"function\": \"getOrder\", \"path\": \"/orders/42\", \"contains\": \"book\" }");
        assertEquals(Smoke.FAILED, result.outcome());
        assertTrue(result.message().contains("does not contain \"book\""), result.message());
    }

    @Test
    void aPlaceholderInThePathIsNotSent() throws Exception {
        Smoke.Result result = run("{ \"function\": \"getOrder\", \"path\": \"/orders/{id}\" }");
        assertEquals(Smoke.FAILED, result.outcome());
        assertTrue(result.message().contains("placeholder"), result.message());
    }

    @Test
    void aRefusedConnectionIsAFailure() throws Exception {
        server.stop(0);
        Smoke.Result result = run("{ \"function\": \"getOrder\", \"path\": \"/orders/42\" }");
        assertEquals(Smoke.FAILED, result.outcome());
        assertTrue(result.message().startsWith("no connection"), result.message());
    }

    @Test
    void theReportListsEveryFunctionOfTheManifest() throws Exception {
        JsonNode report = Smoke.report(json(MANIFEST), url, "abc", Instant.parse("2026-12-01T10:00:00Z"), List.of(
                new Smoke.Result("createOrder", "POST /orders", Smoke.PASSED, 201, null),
                new Smoke.Result("getOrder", "GET /orders/42", Smoke.FAILED, 404, "status 404, expected 2xx")));
        assertEquals("knative", report.path("target").asText());
        assertEquals("abc", report.path("commit").asText());
        assertEquals(4, report.path("functionsTotal").asInt());
        assertEquals(2, report.path("functionsTested").asInt());
        assertFalse(report.path("passed").asBoolean());
        assertEquals(List.of("cleanup:not tested", "createorder:passed", "getorder:failed", "onupload:not tested"),
                report.path("functions").valueStream()
                        .map(f -> f.path("id").asText() + ":" + f.path("result").asText()).toList());
        String md = Smoke.markdown(report);
        assertTrue(md.contains("2 of 4 functions tested, failures"), md);
        assertTrue(md.contains("| getorder | failed | `GET /orders/42` 404 failed: status 404, expected 2xx |"), md);
    }

    @Test
    void untestedFunctionsDoNotFailTheReport() throws Exception {
        JsonNode report = Smoke.report(json(MANIFEST), url, null, Instant.now(), List.of());
        assertTrue(report.path("passed").asBoolean());
        assertEquals(0, report.path("functionsTested").asInt());
        assertNull(report.get("commit"));
    }

    @Test
    void findsTheManifestOfTheBuild() throws Exception {
        Path knative = Files.createDirectories(dir.resolve("deployment/knative"));
        Files.writeString(knative.resolve(Smoke.MANIFEST), MANIFEST);
        assertEquals(knative.resolve(Smoke.MANIFEST), Smoke.findManifest(dir, null));

        Files.writeString(Files.createDirectories(dir.resolve("deployment/aws-terraform")).resolve(Smoke.MANIFEST), MANIFEST);
        MojoExecutionException several = assertThrows(MojoExecutionException.class, () -> Smoke.findManifest(dir, null));
        assertTrue(several.getMessage().contains("aws-terraform, knative"), several.getMessage());
        assertEquals(knative.resolve(Smoke.MANIFEST), Smoke.findManifest(dir, "knative"));
        assertThrows(MojoExecutionException.class, () -> Smoke.findManifest(dir, "gcp-terraform"));
    }

    @Test
    void noManifestTellsToBuildFirst() {
        MojoExecutionException e = assertThrows(MojoExecutionException.class, () -> Smoke.findManifest(dir, null));
        assertTrue(e.getMessage().contains("build the project"), e.getMessage());
    }

    @Test
    void listsTheFunctionsWithoutACase() throws Exception {
        assertEquals(Set.of("cleanup", "onupload"), SmokeInitMojo.missingFunctions(json(MANIFEST), json("""
                [ { "function": "createorder" }, { "function": "getOrder", "enabled": true } ]
                """)));
    }
}
