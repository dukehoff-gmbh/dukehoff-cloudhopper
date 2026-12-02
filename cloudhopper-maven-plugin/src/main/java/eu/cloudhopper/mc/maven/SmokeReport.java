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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Stream;
import org.apache.maven.plugin.MojoExecutionException;

/**
 * The smoke test report: the functions of the application manifest, each passed, failed or not
 * tested, from the results the smoke tests recorded ({@code target/smoke-test-results.json}).
 */
final class SmokeReport {

    /** The manifest file in the root of the generated configuration. */
    static final String MANIFEST = "cloudhopper-manifest.json";

    static final String PASSED = "passed";
    static final String FAILED = "failed";
    static final String NOT_TESTED = "not tested";

    static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private SmokeReport() {
    }

    /**
     * The manifest of the build: the one manifest under {@code <build directory>/deployment/<target>/},
     * of the given target if there are several.
     */
    static Path findManifest(Path buildDirectory, String target) throws MojoExecutionException {
        return findManifest(buildDirectory, target, "cloudhopper.smoke.target");
    }

    /** As {@link #findManifest(Path, String)}, naming the property that chooses the target in the error. */
    static Path findManifest(Path buildDirectory, String target, String targetProperty) throws MojoExecutionException {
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
                    + ": build the project with the profile of a target (e.g. -Pknative)");
        }
        if (manifests.size() > 1) {
            StringJoiner targets = new StringJoiner(", ");
            manifests.forEach(m -> targets.add(m.getParent().getFileName().toString()));
            throw new MojoExecutionException("Manifests of several targets under " + deployment + " (" + targets
                    + "): choose one with -D" + targetProperty + "=<target>");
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

    /**
     * The report. A function failed when a test that called it failed, passed when it was called
     * and all tests that called it passed, and is not tested otherwise.
     */
    static ObjectNode report(JsonNode manifest, JsonNode results, String commit, Instant time) {
        ObjectNode report = MAPPER.createObjectNode();
        for (String field : List.of("project", "projectVersion", "frameworkVersion", "target")) {
            report.put(field, manifest.path(field).asText(""));
        }
        report.put("url", results.path("url").asText(""));
        if (commit != null) {
            report.put("commit", commit);
        }
        report.put("time", time.toString());

        Map<String, FunctionResult> functions = new LinkedHashMap<>();
        for (JsonNode function : manifest.path("functions")) {
            functions.put(function.path("id").asText(), new FunctionResult());
        }
        int testsFailed = 0;
        for (JsonNode test : results.path("tests")) {
            String outcome = test.path("result").asText(PASSED);
            if (outcome.equals(FAILED)) {
                testsFailed++;
            }
            for (JsonNode call : test.path("calls")) {
                String id = call.path("function").asText().toLowerCase(Locale.ROOT);
                FunctionResult function = functions.computeIfAbsent(id, i -> new FunctionResult());
                function.tests.add(test.path("test").asText());
                function.requests.add(call.path("request").asText() + " → " + call.path("status").asInt());
                if (outcome.equals(FAILED)) {
                    function.failed = true;
                }
            }
        }
        ArrayNode list = report.putArray("functions");
        int tested = 0;
        boolean anyFailed = false;
        for (Map.Entry<String, FunctionResult> entry : functions.entrySet()) {
            FunctionResult f = entry.getValue();
            String result = f.tests.isEmpty() ? NOT_TESTED : f.failed ? FAILED : PASSED;
            tested += f.tests.isEmpty() ? 0 : 1;
            anyFailed |= f.failed;
            ObjectNode function = list.addObject();
            function.put("id", entry.getKey());
            function.put("result", result);
            ArrayNode tests = function.putArray("tests");
            f.tests.forEach(tests::add);
            ArrayNode requests = function.putArray("requests");
            f.requests.forEach(requests::add);
        }
        report.put("functionsTotal", functions.size());
        report.put("functionsTested", tested);
        report.put("tests", results.path("tests").size());
        report.put("testsFailed", testsFailed);
        report.put("passed", testsFailed == 0 && !anyFailed);
        return report;
    }

    private static final class FunctionResult {
        final Set<String> tests = new LinkedHashSet<>();
        final Set<String> requests = new LinkedHashSet<>();
        boolean failed;
    }

    /** The functions of the report that no test called. */
    static List<String> notTested(JsonNode report) {
        List<String> ids = new ArrayList<>();
        report.path("functions").forEach(f -> {
            if (f.path("result").asText().equals(NOT_TESTED)) {
                ids.add(f.path("id").asText());
            }
        });
        return ids;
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
                .append(report.path("functionsTotal").asInt()).append(" functions tested by ")
                .append(report.path("tests").asInt()).append(" test(s), ")
                .append(report.path("passed").asBoolean() ? "all passed"
                        : report.path("testsFailed").asInt() + " test(s) failed").append("\n\n");
        md.append("| Function | Result | Tests | Requests |\n|---|---|---|---|\n");
        for (JsonNode function : report.path("functions")) {
            md.append("| ").append(function.path("id").asText()).append(" | ").append(function.path("result").asText())
                    .append(" | ").append(join(function.path("tests"))).append(" | ").append(join(function.path("requests")))
                    .append(" |\n");
        }
        return md.toString();
    }

    private static String join(JsonNode values) {
        StringJoiner joiner = new StringJoiner("<br>");
        values.forEach(v -> joiner.add("`" + v.asText().replace("|", "\\|").replace("`", "'") + "`"));
        return joiner.toString();
    }
}
