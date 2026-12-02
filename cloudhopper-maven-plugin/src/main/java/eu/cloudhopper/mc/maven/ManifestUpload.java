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
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import org.apache.maven.plugin.MojoExecutionException;

/**
 * Sends the application manifest ({@code cloudhopper-manifest.json}) with an HTTP {@code POST} to a
 * URL. Redirects are not followed, so a token never reaches another host.
 */
final class ManifestUpload {

    /** The environment variable with the URL. */
    static final String URL_VARIABLE = "CLOUDHOPPER_MANIFEST_URL";
    /** The environment variable with the token. */
    static final String TOKEN_VARIABLE = "CLOUDHOPPER_MANIFEST_TOKEN";

    private static final int MAX_ERROR_BODY = 200;

    /** The answer of the server. */
    record Result(int status, String body) {

        boolean ok() {
            return status >= 200 && status < 300;
        }

        /** The start of the body on one line, for an error message. */
        String excerpt() {
            String line = body == null ? "" : body.strip().replaceAll("\\s+", " ");
            return line.length() > MAX_ERROR_BODY ? line.substring(0, MAX_ERROR_BODY) + "..." : line;
        }
    }

    private ManifestUpload() {
    }

    /**
     * The URL to send the manifest to: absolute, {@code http} or {@code https}. A token goes only over
     * {@code https}, or over {@code http} to the loopback address (local tests).
     */
    static URI target(String url, boolean withToken) throws MojoExecutionException {
        URI uri;
        try {
            uri = new URI(url.strip());
        } catch (URISyntaxException e) {
            throw new MojoExecutionException("Invalid manifest upload URL: " + e.getMessage(), e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!uri.isAbsolute() || uri.getHost() == null || !(scheme.equals("http") || scheme.equals("https"))) {
            throw new MojoExecutionException("The manifest upload URL must be an absolute http or https URL: " + redacted(uri));
        }
        if (withToken && scheme.equals("http") && !isLoopback(uri.getHost())) {
            throw new MojoExecutionException("Refusing to send the token over plain HTTP to " + redacted(uri)
                    + ": use https (http only to localhost)");
        }
        return uri;
    }

    /** The URL without user info, query and fragment, for log messages. */
    static String redacted(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme() + "://";
        String host = uri.getHost() == null ? "" : uri.getHost();
        String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        return scheme + host + port + path;
    }

    static boolean isLoopback(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.endsWith(".localhost") || h.startsWith("127.")
                || h.equals("[::1]") || h.equals("::1");
    }

    /** Checks that the manifest can be read and is one; returns it. */
    static JsonNode read(Path manifest) throws MojoExecutionException {
        JsonNode json = SmokeReport.readJson(manifest);
        if (!json.has("manifestVersion") || !json.path("functions").isArray()) {
            throw new MojoExecutionException(manifest + " is not an application manifest");
        }
        return json;
    }

    /** Sends the manifest; the token, if any, as {@code Authorization: Bearer}. */
    static Result post(URI uri, Path manifest, String token, Duration timeout) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofFile(manifest));
        if (token != null && !token.isBlank()) {
            request.header("Authorization", "Bearer " + token.strip());
        }
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Result(response.statusCode(), response.body());
    }
}
