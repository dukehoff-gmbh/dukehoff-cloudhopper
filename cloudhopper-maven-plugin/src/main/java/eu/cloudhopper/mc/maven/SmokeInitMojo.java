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
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

/**
 * Creates the smoke test cases {@code src/test/smoke/smoke.json} from the application manifest
 * ({@code cloudhopper-manifest.json}) of the last build: one case per trigger of every function,
 * each with {@code "enabled": false}. Fill in path parameters, query, headers, body and the
 * expected answer, then enable the case; {@code cloudhopper:smoke-test} runs the enabled ones.
 * <p>
 * An existing file stays as it is; the goal lists the functions that have no case in it.
 */
@Mojo(name = "smoke-init", threadSafe = true)
public class SmokeInitMojo extends AbstractMojo {

    /** The build directory with {@code deployment/<target>/cloudhopper-manifest.json}. */
    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private File buildDirectory;

    /** The manifest; by default the one of the build. */
    @Parameter(property = "cloudhopper.smoke.manifest")
    private File manifest;

    /** The target whose manifest to use, if the build directory has several. */
    @Parameter(property = "cloudhopper.smoke.target")
    private String target;

    /** The test cases. */
    @Parameter(property = "cloudhopper.smoke.cases", defaultValue = "${project.basedir}/src/test/smoke/smoke.json")
    private File cases;

    @Override
    public void execute() throws MojoExecutionException {
        Path manifestFile = manifest != null ? manifest.toPath() : Smoke.findManifest(buildDirectory.toPath(), target);
        JsonNode application = Smoke.readJson(manifestFile);
        Path file = cases.toPath();
        if (Files.exists(file)) {
            Set<String> missing = missingFunctions(application, Smoke.readJson(file));
            getLog().info(file + " exists and stays as it is");
            if (!missing.isEmpty()) {
                getLog().warn("Functions without a case in " + file.getFileName() + ": " + String.join(", ", missing)
                        + ". Add cases for them, or move the file away and run cloudhopper:smoke-init again.");
            }
            return;
        }
        ArrayNode initial = Smoke.initialCases(application);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Smoke.WRITER.writeValueAsString(initial) + "\n");
        } catch (IOException e) {
            throw new MojoExecutionException("Cannot write " + file, e);
        }
        getLog().info("Created " + file + " with " + initial.size() + " case(s), all disabled: fill them in and set "
                + "\"enabled\": true");
    }

    /** The functions of the manifest (by ID) that have no case. */
    static Set<String> missingFunctions(JsonNode application, JsonNode cases) {
        Set<String> covered = new TreeSet<>();
        cases.forEach(c -> covered.add(c.path("function").asText().toLowerCase(Locale.ROOT)));
        Set<String> missing = new TreeSet<>();
        for (JsonNode function : application.path("functions")) {
            if (!covered.contains(function.path("id").asText())) {
                missing.add(function.path("id").asText());
            }
        }
        return missing;
    }
}
