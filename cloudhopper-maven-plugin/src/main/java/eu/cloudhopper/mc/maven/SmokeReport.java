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
    /** A test aborted by an assumption ({@code Assumptions.assumeTrue}). */
    static final String ABORTED = "aborted";
    /** The pseudo test of calls outside a test method, as the smoke test library records them. */
    static final String OUTSIDE = "(outside a test)";

    /** The version of the report's format; raised when a field changes or goes away. */
    static final int SCHEMA_VERSION = 1;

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
     * The report.
     * <p>
     * A function failed when a failed test called it, and passed when a passed test called it and
     * no failed test did. It is not tested otherwise: when no test called it, or only tests aborted
     * by an assumption, or only calls outside a test method (e.g. in {@code @BeforeAll}).
     * <p>
     * The report passed when no test failed and, with {@code requireAll}, when it is also
     * {@linkplain #incomplete(JsonNode) complete}.
     *
     * @param commit the commit, or null
     * @param run the URL of the CI run, or null
     */
    static ObjectNode report(JsonNode manifest, JsonNode results, String commit, String run, boolean requireAll,
            Instant time) {
        ObjectNode report = MAPPER.createObjectNode();
        report.put("schemaVersion", SCHEMA_VERSION);
        for (String field : List.of("project", "projectVersion", "frameworkVersion", "target")) {
            report.put(field, manifest.path(field).asText(""));
        }
        report.put("url", results.path("url").asText(""));
        if (commit != null) {
            report.put("commit", commit);
        }
        if (run != null) {
            report.put("run", run);
        }
        report.put("time", time.toString());
        report.put("requireAll", requireAll);

        Map<String, FunctionResult> functions = new LinkedHashMap<>();
        for (JsonNode function : manifest.path("functions")) {
            functions.put(function.path("id").asText(), new FunctionResult());
        }
        int inManifest = functions.size();
        int tests = 0;
        int testsFailed = 0;
        int testsAborted = 0;
        int testsPassed = 0;
        for (JsonNode test : results.path("tests")) {
            String name = test.path("test").asText();
            boolean outside = name.equals(OUTSIDE);
            String outcome = test.path("result").asText(PASSED);
            if (!outside) {
                tests++;
                switch (outcome) {
                    case FAILED -> testsFailed++;
                    case ABORTED -> testsAborted++;
                    case PASSED -> testsPassed++;
                    default -> {
                    }
                }
            }
            for (JsonNode call : test.path("calls")) {
                String id = call.path("function").asText().toLowerCase(Locale.ROOT);
                FunctionResult function = functions.computeIfAbsent(id, i -> new FunctionResult());
                function.tests.add(name);
                function.requests.add(call.path("request").asText() + " → " + call.path("status").asInt());
                function.failed |= outcome.equals(FAILED);
                function.passed |= outcome.equals(PASSED) && !outside;
            }
        }
        ArrayNode list = report.putArray("functions");
        int tested = 0;
        boolean anyFailed = false;
        for (Map.Entry<String, FunctionResult> entry : functions.entrySet()) {
            FunctionResult f = entry.getValue();
            String result = f.failed ? FAILED : f.passed ? PASSED : NOT_TESTED;
            tested += result.equals(NOT_TESTED) ? 0 : 1;
            anyFailed |= f.failed;
            ObjectNode function = list.addObject();
            function.put("id", entry.getKey());
            function.put("result", result);
            ArrayNode testNames = function.putArray("tests");
            f.tests.forEach(testNames::add);
            ArrayNode requests = function.putArray("requests");
            f.requests.forEach(requests::add);
        }
        report.put("functionsTotal", functions.size());
        report.put("functionsInManifest", inManifest);
        report.put("functionsTested", tested);
        report.put("tests", tests);
        report.put("testsPassed", testsPassed);
        report.put("testsFailed", testsFailed);
        report.put("testsAborted", testsAborted);
        report.put("passed", testsFailed == 0 && !anyFailed && !(requireAll && incomplete(report) != null));
        return report;
    }

    /**
     * Why the report does not show every function of the manifest tested, or null: the manifest
     * has no functions, no test passed, or functions are not tested. {@code requireAll} fails the
     * build then.
     */
    static String incomplete(JsonNode report) {
        int total = report.path("functionsTotal").asInt();
        if (report.path("functionsInManifest").asInt() == 0) {
            return "the manifest has no functions";
        }
        if (report.path("testsPassed").asInt() == 0) {
            return "no smoke test passed";
        }
        List<String> notTested = notTested(report);
        if (!notTested.isEmpty()) {
            return notTested.size() + " of " + total + " function(s) not tested: " + String.join(", ", notTested);
        }
        return null;
    }

    private static final class FunctionResult {
        final Set<String> tests = new LinkedHashSet<>();
        final Set<String> requests = new LinkedHashSet<>();
        boolean failed;
        boolean passed;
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
        if (report.has("run")) {
            md.append(", [CI run](").append(report.path("run").asText()).append(')');
        }
        md.append("\n\n").append(report.path("functionsTested").asInt()).append(" of ")
                .append(report.path("functionsTotal").asInt()).append(" functions tested by ")
                .append(report.path("tests").asInt()).append(" test(s): ")
                .append(report.path("testsPassed").asInt()).append(" passed, ")
                .append(report.path("testsFailed").asInt()).append(" failed, ")
                .append(report.path("testsAborted").asInt()).append(" aborted. ");
        String incomplete = incomplete(report);
        if (report.path("requireAll").asBoolean()) {
            md.append(incomplete == null ? "Every function is tested, as `cloudhopper.smoke.requireAll` requires."
                    : "**Incomplete, `cloudhopper.smoke.requireAll` fails the run: " + incomplete + ".**");
        } else {
            md.append("`cloudhopper.smoke.requireAll` is off: untested functions do not fail the run.");
        }
        md.append("\n\n**").append(report.path("passed").asBoolean() ? "Passed" : "Failed").append("**\n\n");
        List<String> notTested = notTested(report);
        if (!notTested.isEmpty()) {
            md.append("### Not tested\n\n");
            notTested.forEach(id -> md.append("- `").append(id).append("`\n"));
            md.append('\n');
        }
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
