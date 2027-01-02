package eu.cloudhopper.mc.generator.bindings.gcp.cloudrun;

/*-
 * #%L
 * generator-bindings-gcp-cloudrun - a library from the "Cloudhopper" project.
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

import com.fasterxml.jackson.databind.JsonNode;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.ServiceOptions;
import com.google.cloud.tools.jib.api.Containerizer;
import com.google.cloud.tools.jib.api.Jib;
import com.google.cloud.tools.jib.api.JibContainer;
import com.google.cloud.tools.jib.api.RegistryImage;
import com.google.cloud.tools.jib.api.TarImage;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import eu.cloudhopper.mc.generator.bindings.gcp.terraform.TestContextGcp;
import eu.cloudhopper.mc.test.support.TerraformUtil;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * The TCK on gcp-cloudrun: the application in one Cloud Run service per identity, the data
 * resources as on gcp-terraform. Before the Terraform is applied, the image of the application
 * is pushed to Artifact Registry: the image in {@code CLOUDHOPPER_TCK_IMAGE} if set, else the
 * image saved with {@code docker save} to the file in {@code CLOUDHOPPER_TCK_IMAGE_TAR} (the
 * native image, built from the generated Dockerfile), otherwise one built from the executable
 * jar of this build, like the generated Dockerfile for the JVM does.
 */
public class TestContextGcpCloudRun extends TestContextGcp {

    private static volatile String image;

    public TestContextGcpCloudRun() {
        super("gcp-cloudrun");
    }

    @Override
    protected void beforeApply() throws Exception {
        String given = System.getenv("CLOUDHOPPER_TCK_IMAGE");
        if (given != null && !given.isBlank()) {
            image = given.trim();
            System.out.println("📦 The application image " + image);
            return;
        }
        String project = ServiceOptions.getDefaultProjectId();
        String region = System.getenv().getOrDefault("GCP_REGION", "us-central1");
        createRepository(project, region);
        String name = region + "-docker.pkg.dev/" + project + "/" + REPOSITORY + "/application:tck-" + System.currentTimeMillis();
        Containerizer target = Containerizer.to(RegistryImage.named(name).addCredential("oauth2accesstoken", getAccessToken()));
        String tar = System.getenv("CLOUDHOPPER_TCK_IMAGE_TAR");
        JibContainer container;
        if (tar != null && !tar.isBlank()) {
            // the saved image as it is, entrypoint included
            container = Jib.from(TarImage.at(Path.of(tar.trim()))).containerize(target);
        } else {
            Path jar = executableJar();
            container = Jib.from("eclipse-temurin:21-jre")
                    .addLayer(List.of(jar), AbsoluteUnixPath.get("/app"))
                    .setEntrypoint("java", "-jar", "/app/" + jar.getFileName())
                    .containerize(target);
        }
        image = name.substring(0, name.lastIndexOf(':')) + "@" + container.getDigest();
        System.out.println("📦 Pushed the application " + image);
    }

    private static Path executableJar() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("user.dir"), "target"))) {
            return files.filter(f -> f.getFileName().toString().endsWith("-cloudrun.jar")).findFirst()
                    .orElseThrow(() -> new IllegalStateException("No executable jar *-cloudrun.jar in target: mvn package first"));
        }
    }

    @Override
    protected Map<String, String> terraformEnvironment() {
        Map<String, String> environment = super.terraformEnvironment();
        if (image != null) {
            environment.put("TF_VAR_image", image);
        } else {
            // destroy: any value, the services are removed
            environment.putIfAbsent("TF_VAR_image", "us-docker.pkg.dev/cloudrun/container/hello");
        }
        // the TCK calls the functions directly with an ID token of its own account
        String caller = caller();
        if (caller != null) {
            environment.put("TF_VAR_cloudhopper_internal_callers", "[\"" + caller + "\"]");
        }
        return environment;
    }

    /** The service account of the TCK's credentials, or {@code null} for other credentials. */
    private static String caller() {
        try {
            return GoogleCredentials.getApplicationDefault() instanceof ServiceAccountCredentials account
                    ? account.getClientEmail() : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** Cloud Run accepts ID tokens for the address of the service; a function is a path of it. */
    @Override
    protected String idTokenAudience(String url) {
        URI uri = URI.create(url);
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    /** The services of the function's identity: the internal one and, with routes, the public one. */
    @Override
    protected List<String> serviceNames(String functionName) {
        String unit = unit(functionName);
        JsonNode outputs = outputs();
        List<String> names = new java.util.ArrayList<>();
        for (String output : List.of("service_names", "http_service_names")) {
            JsonNode name = outputs.path(output).path("value").path(unit);
            if (name.isTextual()) {
                names.add(name.asText());
            }
        }
        if (names.isEmpty()) {
            throw new IllegalStateException("No service for function " + functionName);
        }
        return names;
    }

    /** The internal service of the function's identity: events, schedules and direct calls. */
    @Override
    public String getInternalUrl(String functionName) {
        JsonNode url = outputs().path("service_urls").path("value").path(unit(functionName));
        if (!url.isTextual()) {
            throw new IllegalStateException("No internal service for function " + functionName);
        }
        return url.asText().replaceAll("/+$", "");
    }

    /** An ID token of the TCK's account, one of the callers the internal services accept. */
    @Override
    public java.util.Map<String, String> getInternalHeaders(String internalUrl) {
        try {
            return java.util.Map.of("Authorization", "Bearer " + fetchIdToken(idTokenAudience(internalUrl)));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot get an ID token for " + internalUrl, e);
        }
    }

    @Override
    public java.util.Set<String> supportedCapabilities() {
        java.util.Set<String> capabilities = new java.util.HashSet<>(super.supportedCapabilities());
        capabilities.add(eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.ENDPOINT_ISOLATION);
        // one concurrency for every service (cloudhopper_concurrency), none per function
        capabilities.remove(eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.REQUEST_CONCURRENCY);
        return capabilities;
    }

    /** The identity of a function (META-INF/function-units.properties). */
    private String unit(String functionName) {
        Properties units = new Properties();
        try (InputStream in = Files.newInputStream(terraformDir.resolve("META-INF").resolve("function-units.properties"))) {
            units.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the identities of the functions", e);
        }
        String unit = units.getProperty(functionName.toLowerCase(java.util.Locale.ROOT));
        if (unit == null) {
            throw new IllegalStateException("No identity for function " + functionName);
        }
        return unit;
    }

    private JsonNode outputs() {
        try {
            return TerraformUtil.readTerraformOutput(terraformDir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the Terraform outputs", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The routes are public services (invoker_iam_disabled); there are no API functions. */
    @Override
    protected void afterApply() {
    }
}
