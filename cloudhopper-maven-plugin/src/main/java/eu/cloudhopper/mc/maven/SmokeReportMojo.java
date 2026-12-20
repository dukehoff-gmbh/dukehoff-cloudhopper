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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

/**
 * Writes the smoke test report after the smoke tests ({@code @CloudhopperSmokeTest} classes run by
 * Failsafe): {@code target/smoke-test-report.json} and {@code target/smoke-test-report.md} list
 * every function of the application manifest as passed, failed or not tested, with the tests that
 * called it. In a GitHub Actions job the Markdown is also added to the job summary.
 * <p>
 * With {@code cloudhopper.smoke.requireAll} the build fails while a function is not tested, the
 * manifest has no functions or no test passed; the report is written first.
 * Failed tests fail the build through Failsafe's {@code verify}, not here.
 */
@Mojo(name = "smoke-report", defaultPhase = LifecyclePhase.POST_INTEGRATION_TEST, threadSafe = true)
public class SmokeReportMojo extends AbstractMojo {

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

    /** The results the smoke tests recorded. */
    @Parameter(property = "cloudhopper.smoke.results", defaultValue = "${project.build.directory}/smoke-test-results.json")
    private File results;

    /**
     * Fails the build while a function of the manifest is not tested by a passed smoke test, the
     * manifest has no functions or no smoke test passed.
     */
    @Parameter(property = "cloudhopper.smoke.requireAll", defaultValue = "false")
    private boolean requireAll;

    /** Skips the goal; also skipped with {@code skipITs} or {@code skipTests}. */
    @Parameter(property = "cloudhopper.smoke.skip", defaultValue = "false")
    private boolean skip;

    @Parameter(property = "skipITs", defaultValue = "false")
    private boolean skipITs;

    @Parameter(property = "skipTests", defaultValue = "false")
    private boolean skipTests;

    @Parameter(defaultValue = "${session}", readonly = true)
    private org.apache.maven.execution.MavenSession session;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (skip || skipITs || skipTests) {
            getLog().info("Skipping the smoke test report");
            return;
        }
        Path manifestFile = manifest != null ? manifest.toPath() : SmokeReport.findManifest(buildDirectory.toPath(), target);
        if (!results.isFile()) {
            throw new MojoFailureException("No smoke test results in " + results + ": no test annotated with"
                    + " @CloudhopperSmokeTest ran. Name smoke test classes *IT and run them with Failsafe.");
        }
        if (session != null && session.getRequest().getStartTime() != null
                && results.lastModified() < session.getRequest().getStartTime().getTime()) {
            throw new MojoFailureException("The smoke test results " + results + " are from an earlier build: no test"
                    + " annotated with @CloudhopperSmokeTest ran in this one");
        }
        ObjectNode report = SmokeReport.report(SmokeReport.readJson(manifestFile), SmokeReport.readJson(results.toPath()),
                commit(), run(), requireAll, Instant.now());
        write(report);
        List<String> notTested = SmokeReport.notTested(report);
        getLog().info("Smoke test: " + report.path("functionsTested").asInt() + " of " + report.path("functionsTotal").asInt()
                + " function(s) tested by " + report.path("tests").asInt() + " test(s), "
                + report.path("testsAborted").asInt() + " aborted");
        if (!notTested.isEmpty()) {
            getLog().warn("Not tested by a smoke test: " + String.join(", ", notTested));
        }
        String incomplete = SmokeReport.incomplete(report);
        if (requireAll && incomplete != null) {
            throw new MojoFailureException("Smoke test incomplete (cloudhopper.smoke.requireAll): " + incomplete);
        }
    }

    /** The URL of the GitHub Actions run, if the build runs in one. */
    static String run(java.util.function.Function<String, String> env) {
        String server = env.apply("GITHUB_SERVER_URL");
        String repository = env.apply("GITHUB_REPOSITORY");
        String id = env.apply("GITHUB_RUN_ID");
        if (server == null || server.isBlank() || repository == null || repository.isBlank() || id == null || id.isBlank()) {
            return null;
        }
        return server + "/" + repository + "/actions/runs/" + id;
    }

    private static String run() {
        return run(System::getenv);
    }

    private void write(JsonNode report) throws MojoExecutionException {
        Path json = buildDirectory.toPath().resolve("smoke-test-report.json");
        Path md = buildDirectory.toPath().resolve("smoke-test-report.md");
        String markdown = SmokeReport.markdown(report);
        try {
            Files.createDirectories(buildDirectory.toPath());
            Files.writeString(json, SmokeReport.MAPPER.writeValueAsString(report) + "\n");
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
