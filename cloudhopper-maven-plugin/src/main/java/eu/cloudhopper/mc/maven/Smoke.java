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

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Stream;
import org.apache.maven.plugin.MojoExecutionException;

/**
 * The smoke tests of {@code cloudhopper:smoke-init} and {@code cloudhopper:smoke-test}: reads the
 * application manifest, creates the test cases from it, runs the enabled cases against a base URL
 * and writes the report.
 */
final class Smoke {

    /** The manifest file in the root of the generated configuration. */
    static final String MANIFEST = "cloudhopper-manifest.json";

    static final String PASSED = "passed";
    static final String FAILED = "failed";
    static final String NOT_TESTED = "not tested";

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** Writes JSON as people write it: {@code "key": value}, one array element per line. */
    static final ObjectWriter WRITER = MAPPER.writer(new DefaultPrettyPrinter()
            .withSeparators(Separators.createDefaultInstance().withObjectFieldValueSpacing(Separators.Spacing.AFTER))
            .withArrayIndenter(DefaultIndenter.SYSTEM_LINEFEED_INSTANCE));

    private Smoke() {
    }

    /**
     * The manifest of the build: the given file, else the one manifest under
     * {@code <build directory>/deployment/<target>/}, of the given target if there are several.
     */
    static Path findManifest(Path buildDirectory, String target) throws MojoExecutionException {
        Path deployment = buildDirectory.resolve("deployment");
        if (target != null && !target.isBlank()) {
            Path manifest = deployment.resolve(target).resolve(MANIFEST);
            if (!Files.isRegularFile(manifest)) {
                throw new MojoExecutionException("No " + MANIFEST + " in " + manifest.getParent()
                        + ": build with the profile -P" + target + " first");
            }
            return manifest;
        }
        List<Path> manifests;
        try (Stream<Path> dirs = Files.isDirectory(deployment) ? Files.list(deployment) : Stream.empty()) {
            manifests = dirs.map(dir -> dir.resolve(MANIFEST)).filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            throw new MojoExecutionException("Cannot read " + deployment, e);
        }
        if (manifests.isEmpty()) {
            throw new MojoExecutionException("No " + MANIFEST + " under " + deployment
                    + ": build the project with the profile of a target first (e.g. mvn package -Pknative)");
        }
        if (manifests.size() > 1) {
            StringJoiner targets = new StringJoiner(", ");
            manifests.forEach(m -> targets.add(m.getParent().getFileName().toString()));
            throw new MojoExecutionException("Manifests of several targets under " + deployment + " (" + targets
                    + "): choose one with -Dcloudhopper.smoke.target=<target>");
        }
        return manifests.get(0);
    }

    static JsonNode readJson(Path file) throws MojoExecutionException {
        try {
            return MAPPER.readTree(file.toFile());
        } catch (IOException e) {
            throw new MojoExecutionException("Cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** One disabled case per trigger of every function of the manifest. */
    static ArrayNode initialCases(JsonNode manifest) {
        ArrayNode cases = MAPPER.createArrayNode();
        for (JsonNode function : manifest.path("functions")) {
            String name = function.path("id").asText();
            JsonNode triggers = function.path("triggers");
            if (triggers.isEmpty()) {
                cases.add(newCase(name, "POST", "/functions/" + name, MAPPER.createObjectNode()));
            }
            for (JsonNode trigger : triggers) {
                switch (trigger.path("type").asText()) {
                    case "http" -> {
                        String method = trigger.path("method").asText("GET").toUpperCase(Locale.ROOT);
                        boolean body = !method.equals("GET") && !method.equals("DELETE") && !method.equals("HEAD");
                        cases.add(newCase(name, method, trigger.path("path").asText("/"),
                                body ? MAPPER.createObjectNode() : null));
                    }
                    case "schedule" -> cases.add(newCase(name, "POST", "/schedules/" + name, null));
                    case "event" -> {
                        ObjectNode event = MAPPER.createObjectNode();
                        if ("storage".equals(trigger.path("source").asText())) {
                            event.put("bucket", trigger.path("name").asText());
                            event.put("key", "smoke-test.txt");
                            event.put("size", 0);
                        }
                        cases.add(newCase(name, "POST", "/events/" + name, event));
                    }
                    default -> {
                        // a trigger type of a newer manifest: no case
                    }
                }
            }
        }
        return cases;
    }

    private static ObjectNode newCase(String function, String method, String path, JsonNode body) {
        ObjectNode c = MAPPER.createObjectNode();
        c.put("function", function);
        c.put("enabled", false);
        c.put("method", method);
        c.put("path", path);
        c.putObject("query");
        c.putObject("headers");
        if (body != null) {
            c.set("body", body);
        }
        return c;
    }

    /** The result of one case. */
    record Result(String function, String request, String outcome, int status, String message) {
    }

    /**
     * Runs one enabled case.
     *
     * @param wait how long a refused connection is retried, for a service that is still starting
     */
    static Result run(HttpClient http, String baseUrl, JsonNode c, Duration timeout, Duration wait) {
        String function = c.path("function").asText();
        String method = c.path("method").asText("GET").toUpperCase(Locale.ROOT);
        String path = c.path("path").asText("/");
        String request = method + " " + path;
        if (path.contains("{")) {
            return new Result(function, request, FAILED, 0,
                    "the path still has a placeholder: fill it in in smoke.json");
        }
        String body = null;
        JsonNode bodyNode = c.get("body");
        if (bodyNode != null && !bodyNode.isNull()) {
            body = bodyNode.isTextual() ? bodyNode.asText() : bodyNode.toString();
        }
        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(URI.create(join(baseUrl, path) + query(c.path("query")))).timeout(timeout)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
        } catch (IllegalArgumentException e) {
            return new Result(function, request, FAILED, 0, "invalid request: " + e.getMessage());
        }
        if (body != null && !c.path("headers").has("Content-Type") && (bodyNode.isObject() || bodyNode.isArray())) {
            builder.header("Content-Type", "application/json");
        }
        c.path("headers").fields().forEachRemaining(h -> builder.header(h.getKey(), h.getValue().asText()));
        HttpResponse<String> response;
        Instant deadline = Instant.now().plus(wait);
        while (true) {
            try {
                response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                break;
            } catch (java.net.ConnectException e) {
                if (Instant.now().isAfter(deadline)) {
                    return new Result(function, request, FAILED, 0, "no connection to " + baseUrl);
                }
                sleep();
            } catch (IOException e) {
                return new Result(function, request, FAILED, 0, "no answer: " + e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new Result(function, request, FAILED, 0, "interrupted");
            }
        }
        String problem = problem(c, response.statusCode(), response.body());
        return new Result(function, request, problem == null ? PASSED : FAILED, response.statusCode(), problem);
    }

    /** Why an answer does not match the case: a status other than the expected one (any 2xx without one) or a missing text. */
    static String problem(JsonNode c, int status, String body) {
        JsonNode expected = c.get("status");
        boolean statusMatches = expected == null || expected.isNull() ? status >= 200 && status < 300
                : status == expected.asInt();
        if (!statusMatches) {
            return "status " + status + ", expected " + (expected == null || expected.isNull() ? "2xx" : expected.asInt())
                    + "; answer: " + abbreviate(body);
        }
        String contains = c.path("contains").asText("");
        if (!contains.isEmpty() && (body == null || !body.contains(contains))) {
            return "the answer does not contain \"" + contains + "\"; answer: " + abbreviate(body);
        }
        return null;
    }

    private static String join(String baseUrl, String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return base + (path.startsWith("/") ? path : "/" + path);
    }

    private static String query(JsonNode query) {
        StringJoiner joiner = new StringJoiner("&", "?", "");
        joiner.setEmptyValue("");
        query.fields().forEachRemaining(q -> joiner.add(URLEncoder.encode(q.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(q.getValue().asText(), StandardCharsets.UTF_8)));
        return joiner.toString();
    }

    /**
     * The report: the manifest's metadata and, for every function of the manifest, the results of
     * its cases, or "not tested".
     */
    static ObjectNode report(JsonNode manifest, String url, String commit, Instant time, List<Result> results) {
        ObjectNode report = MAPPER.createObjectNode();
        for (String field : List.of("project", "projectVersion", "frameworkVersion", "target")) {
            report.put(field, manifest.path(field).asText(""));
        }
        report.put("url", url);
        if (commit != null) {
            report.put("commit", commit);
        }
        report.put("time", time.toString());
        Map<String, List<Result>> byFunction = new LinkedHashMap<>();
        for (JsonNode function : manifest.path("functions")) {
            byFunction.put(function.path("id").asText(), new ArrayList<>());
        }
        results.forEach(r -> byFunction.computeIfAbsent(r.function().toLowerCase(Locale.ROOT), id -> new ArrayList<>()).add(r));
        ArrayNode functions = report.putArray("functions");
        boolean passed = true;
        int tested = 0;
        for (Map.Entry<String, List<Result>> entry : byFunction.entrySet()) {
            ObjectNode function = functions.addObject();
            function.put("id", entry.getKey());
            String outcome = entry.getValue().isEmpty() ? NOT_TESTED
                    : entry.getValue().stream().allMatch(r -> r.outcome().equals(PASSED)) ? PASSED : FAILED;
            function.put("result", outcome);
            passed &= !outcome.equals(FAILED);
            tested += outcome.equals(NOT_TESTED) ? 0 : 1;
            ArrayNode cases = function.putArray("cases");
            for (Result r : entry.getValue()) {
                ObjectNode c = cases.addObject();
                c.put("request", r.request());
                c.put("result", r.outcome());
                if (r.status() > 0) {
                    c.put("status", r.status());
                }
                if (r.message() != null) {
                    c.put("message", r.message());
                }
            }
        }
        report.put("functionsTotal", byFunction.size());
        report.put("functionsTested", tested);
        report.put("passed", passed);
        return report;
    }

    /** The report as Markdown, for the summary of a CI run. */
    static String markdown(JsonNode report) {
        StringBuilder md = new StringBuilder("## Smoke test: ").append(report.path("target").asText()).append("\n\n");
        md.append(report.path("project").asText()).append(' ').append(report.path("projectVersion").asText())
                .append(", Cloudhopper ").append(report.path("frameworkVersion").asText());
        if (report.has("commit")) {
            md.append(", commit `").append(report.path("commit").asText()).append('`');
        }
        md.append("\n\n").append(report.path("functionsTested").asInt()).append(" of ")
                .append(report.path("functionsTotal").asInt()).append(" functions tested, ")
                .append(report.path("passed").asBoolean() ? "all passed" : "failures").append("\n\n");
        md.append("| Function | Result | Cases |\n|---|---|---|\n");
        for (JsonNode function : report.path("functions")) {
            StringJoiner cases = new StringJoiner("<br>");
            for (JsonNode c : function.path("cases")) {
                cases.add("`" + c.path("request").asText() + "` " + (c.has("status") ? c.path("status").asInt() + " " : "")
                        + c.path("result").asText() + (c.has("message") ? ": " + escape(c.path("message").asText()) : ""));
            }
            md.append("| ").append(function.path("id").asText()).append(" | ").append(function.path("result").asText())
                    .append(" | ").append(cases).append(" |\n");
        }
        return md.toString();
    }

    private static String escape(String text) {
        return abbreviate(text).replace("|", "\\|").replace("\n", " ");
    }

    static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 200 ? text : text.substring(0, 197) + "...";
    }

    private static void sleep() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
