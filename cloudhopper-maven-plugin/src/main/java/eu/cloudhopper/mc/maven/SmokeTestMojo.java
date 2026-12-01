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
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

/**
 * Runs the enabled smoke test cases of {@code src/test/smoke/smoke.json} against a deployed
 * application, e.g. {@code mvn cloudhopper:smoke-test -Dcloudhopper.smoke.url=http://...}.
 * <p>
 * A case passes when the answer has the expected {@code status} (any 2xx without one) and
 * contains the text {@code contains}, if given. The report
 * {@code target/smoke-test-report.json} lists every function of the application manifest as
 * passed, failed or not tested, and {@code target/smoke-test-report.md} summarizes it; in a
 * GitHub Actions job the summary is also added to the job summary.
 */
@Mojo(name = "smoke-test", threadSafe = true)
public class SmokeTestMojo extends AbstractMojo {

    /** The base URL of the deployed application, e.g. http://shop.default.localhost:31080. */
    @Parameter(property = "cloudhopper.smoke.url", required = true)
    private String url;

    /** The build directory with {@code deployment/<target>/cloudhopper-manifest.json}. */
    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private File buildDirectory;

    /** The project directory, for the commit. */
    @Parameter(defaultValue = "${project.basedir}", readonly = true)
    private File baseDirectory;

    /** The manifest; by default the one of the build. */
    @Parameter(property = "cloudhopper.smoke.manifest")
    private File manifest;

    /** The target whose manifest to use, if the build directory has several. */
    @Parameter(property = "cloudhopper.smoke.target")
    private String target;

    /** The test cases. */
    @Parameter(property = "cloudhopper.smoke.cases", defaultValue = "${project.basedir}/src/test/smoke/smoke.json")
    private File cases;

    /** Fails the build while a function of the manifest has no enabled case. */
    @Parameter(property = "cloudhopper.smoke.requireAll", defaultValue = "false")
    private boolean requireAll;

    /** The timeout of one request, in seconds. */
    @Parameter(property = "cloudhopper.smoke.timeout", defaultValue = "60")
    private int timeout;

    /** How long a refused connection is retried, in seconds, for a service that is still starting. */
    @Parameter(property = "cloudhopper.smoke.wait", defaultValue = "60")
    private int wait;

    /** Skips the goal. */
    @Parameter(property = "cloudhopper.smoke.skip", defaultValue = "false")
    private boolean skip;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (skip) {
            getLog().info("Skipping the smoke test");
            return;
        }
        Path manifestFile = manifest != null ? manifest.toPath() : Smoke.findManifest(buildDirectory.toPath(), target);
        JsonNode application = Smoke.readJson(manifestFile);
        List<JsonNode> enabled = enabledCases(application);
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        List<Smoke.Result> results = new ArrayList<>();
        for (JsonNode c : enabled) {
            Smoke.Result result = Smoke.run(http, url, c, Duration.ofSeconds(timeout), Duration.ofSeconds(wait));
            results.add(result);
            String line = result.function() + ": " + result.request() + (result.status() > 0 ? " → " + result.status() : "");
            if (result.outcome().equals(Smoke.PASSED)) {
                getLog().info("✔ " + line);
            } else {
                getLog().error("✘ " + line + ": " + result.message());
            }
        }
        ObjectNode report = Smoke.report(application, url, commit(), Instant.now(), results);
        writeReport(report);

        int total = report.path("functionsTotal").asInt();
        int tested = report.path("functionsTested").asInt();
        if (tested < total) {
            List<String> untested = new ArrayList<>();
            report.path("functions").forEach(f -> {
                if (f.path("result").asText().equals(Smoke.NOT_TESTED)) {
                    untested.add(f.path("id").asText());
                }
            });
            String message = "Not tested (no enabled case): " + String.join(", ", untested);
            if (!cases.isFile()) {
                message += ". Create the cases with cloudhopper:smoke-init.";
            }
            getLog().warn(message);
        }
        if (!report.path("passed").asBoolean()) {
            long failed = results.stream().filter(r -> !r.outcome().equals(Smoke.PASSED)).count();
            throw new MojoFailureException("Smoke test failed: " + failed + " of " + results.size() + " case(s)");
        }
        if (requireAll && tested < total) {
            throw new MojoFailureException("Smoke test incomplete: " + (total - tested) + " of " + total
                    + " function(s) have no enabled case (cloudhopper.smoke.requireAll)");
        }
        getLog().info("Smoke test passed: " + results.size() + " case(s), " + tested + " of " + total + " function(s) tested");
    }

    /** The enabled cases; a case of a function the manifest does not know is an error. */
    private List<JsonNode> enabledCases(JsonNode application) throws MojoExecutionException {
        List<JsonNode> enabled = new ArrayList<>();
        if (!cases.isFile()) {
            return enabled;
        }
        Set<String> functions = new HashSet<>();
        application.path("functions").forEach(f -> functions.add(f.path("id").asText()));
        JsonNode all = Smoke.readJson(cases.toPath());
        if (!all.isArray()) {
            throw new MojoExecutionException(cases + ": expected a list of cases");
        }
        for (JsonNode c : all) {
            if (!c.path("enabled").asBoolean(false)) {
                continue;
            }
            String function = c.path("function").asText("");
            if (!functions.contains(function.toLowerCase(Locale.ROOT))) {
                throw new MojoExecutionException(cases + ": the function \"" + function
                        + "\" is not in the application manifest (renamed or removed?)");
            }
            enabled.add(c);
        }
        return enabled;
    }

    private void writeReport(ObjectNode report) throws MojoExecutionException {
        Path json = buildDirectory.toPath().resolve("smoke-test-report.json");
        Path md = buildDirectory.toPath().resolve("smoke-test-report.md");
        String markdown = Smoke.markdown(report);
        try {
            Files.createDirectories(buildDirectory.toPath());
            Files.writeString(json, Smoke.WRITER.writeValueAsString(report) + "\n");
            Files.writeString(md, markdown);
            String summary = System.getenv("GITHUB_STEP_SUMMARY");
            if (summary != null && !summary.isBlank()) {
                Files.writeString(Path.of(summary), markdown + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Cannot write the report " + json, e);
        }
        getLog().info("Report: " + json);
    }

    /** The commit of the CI run, else of the working directory, if any. */
    private String commit() {
        for (String variable : List.of("GITHUB_SHA", "CI_COMMIT_SHA")) {
            String sha = System.getenv(variable);
            if (sha != null && !sha.isBlank()) {
                return sha;
            }
        }
        try {
            Process git = new ProcessBuilder("git", "rev-parse", "HEAD").directory(baseDirectory)
                    .redirectErrorStream(true).start();
            String out = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return git.waitFor(10, TimeUnit.SECONDS) && git.exitValue() == 0 && out.matches("[0-9a-f]{40}") ? out : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
