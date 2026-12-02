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
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.building.SettingsProblem;
import org.apache.maven.settings.crypto.DefaultSettingsDecryptionRequest;
import org.apache.maven.settings.crypto.SettingsDecrypter;
import org.apache.maven.settings.crypto.SettingsDecryptionResult;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * Uploads the application manifest of the build ({@code target/deployment/<target>/cloudhopper-manifest.json})
 * with an HTTP {@code POST} to a configurable URL, for tools that collect the manifests of several
 * projects and targets.
 * <p>
 * The goal is not bound to a phase: call it after the build ({@code mvn package -Paws-terraform
 * cloudhopper:manifest-upload}) or bind it yourself. Without a URL it does nothing. A failed upload
 * only logs a warning, unless {@code cloudhopper.manifest.failOnError} is set.
 * <p>
 * The URL comes from {@code -Dcloudhopper.manifest.url}, the environment variable
 * {@code CLOUDHOPPER_MANIFEST_URL} or {@code <url>} in the configuration of the server entry in
 * {@code settings.xml}. The token, if any, comes from the environment variable
 * {@code CLOUDHOPPER_MANIFEST_TOKEN} or the password of the server entry, never from the POM, and
 * is sent as {@code Authorization: Bearer}, only over HTTPS.
 */
@Mojo(name = "manifest-upload", threadSafe = true)
public class ManifestUploadMojo extends AbstractMojo {

    /** The build directory with {@code deployment/<target>/cloudhopper-manifest.json}. */
    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private File buildDirectory;

    /** The manifest; by default the one of the build. */
    @Parameter(property = "cloudhopper.manifest.file")
    private File manifest;

    /** The target whose manifest to upload, if the build directory has several. */
    @Parameter(property = "cloudhopper.manifest.target")
    private String target;

    /** The URL to send the manifest to. */
    @Parameter(property = "cloudhopper.manifest.url")
    private String url;

    /** The server entry in {@code settings.xml} with the token (password) and optionally the URL. */
    @Parameter(property = "cloudhopper.manifest.serverId", defaultValue = "cloudhopper-manifest")
    private String serverId;

    /** Fails the build when the upload fails or no URL is configured, instead of logging a warning. */
    @Parameter(property = "cloudhopper.manifest.failOnError", defaultValue = "false")
    private boolean failOnError;

    /** The timeout of the connection and of the request, in seconds. */
    @Parameter(property = "cloudhopper.manifest.timeout", defaultValue = "30")
    private int timeout;

    /** Skips the goal. */
    @Parameter(property = "cloudhopper.manifest.skip", defaultValue = "false")
    private boolean skip;

    @Parameter(defaultValue = "${settings}", readonly = true)
    private Settings settings;

    @Component
    private SettingsDecrypter decrypter;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (skip) {
            getLog().info("Skipping the manifest upload");
            return;
        }
        Server server = server();
        String address = firstOf(url, System.getenv(ManifestUpload.URL_VARIABLE), serverUrl(server));
        if (address == null) {
            String message = "No URL for the manifest upload: set -Dcloudhopper.manifest.url, " + ManifestUpload.URL_VARIABLE
                    + " or <url> in the configuration of the server '" + serverId + "' in settings.xml";
            if (failOnError) {
                throw new MojoFailureException(message);
            }
            getLog().info(message + "; skipping");
            return;
        }
        try {
            String token = firstOf(System.getenv(ManifestUpload.TOKEN_VARIABLE), server == null ? null : server.getPassword());
            URI uri = ManifestUpload.target(address, token != null);
            Path file = manifest != null ? manifest.toPath()
                    : SmokeReport.findManifest(buildDirectory.toPath(), target, "cloudhopper.manifest.target");
            JsonNode json = ManifestUpload.read(file);
            String what = json.path("project").asText() + " (" + json.path("target").asText() + ", "
                    + json.path("functions").size() + " function(s))";
            ManifestUpload.Result result = ManifestUpload.post(uri, file, token, Duration.ofSeconds(Math.max(1, timeout)));
            if (result.ok()) {
                getLog().info("Uploaded the manifest of " + what + " to " + ManifestUpload.redacted(uri)
                        + ": HTTP " + result.status());
            } else {
                fail("Manifest upload to " + ManifestUpload.redacted(uri) + " failed: HTTP " + result.status()
                        + (result.excerpt().isEmpty() ? "" : " " + result.excerpt()), null);
            }
        } catch (MojoExecutionException e) {
            fail(e.getMessage(), e);
        } catch (IOException e) {
            fail("Manifest upload failed: " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail("Manifest upload interrupted", e);
        }
    }

    private void fail(String message, Exception cause) throws MojoFailureException {
        if (failOnError) {
            throw new MojoFailureException(message, cause);
        }
        getLog().warn(message + " (the build continues; -Dcloudhopper.manifest.failOnError=true fails it)");
    }

    /** The server entry with decrypted password, if there is one. */
    private Server server() {
        Server server = settings == null ? null : settings.getServer(serverId);
        if (server == null || decrypter == null) {
            return server;
        }
        SettingsDecryptionResult result = decrypter.decrypt(new DefaultSettingsDecryptionRequest(server));
        for (SettingsProblem problem : result.getProblems()) {
            getLog().warn("Server '" + serverId + "' in settings.xml: " + problem.getMessage());
        }
        return result.getServer() != null ? result.getServer() : server;
    }

    private static String serverUrl(Server server) {
        if (server != null && server.getConfiguration() instanceof Xpp3Dom configuration) {
            Xpp3Dom child = configuration.getChild("url");
            return child == null ? null : child.getValue();
        }
        return null;
    }

    private static String firstOf(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }
}
