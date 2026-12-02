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

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestUploadTest {

    private static final String MANIFEST = """
            { "manifestVersion": 1, "project": "com.example.shop", "projectVersion": "1.4.0",
              "frameworkVersion": "1.14.0", "target": "knative",
              "functions": [ { "id": "createorder" }, { "id": "getorder" } ] }
            """;

    /** A request the test server received. */
    record Received(String method, String path, String contentType, String authorization, String body) {
    }

    @TempDir
    Path dir;

    private HttpServer server;
    private final List<Received> received = new ArrayList<>();
    private volatile int status = 200;
    private volatile String answer = "{\"stored\":true}";
    private volatile String location;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            synchronized (received) {
                received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("Authorization"), new String(body, StandardCharsets.UTF_8)));
            }
            if (location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
            if (out.length > 0) {
                exchange.getResponseBody().write(out);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI url(String path) {
        return URI.create("http://localhost:" + server.getAddress().getPort() + path);
    }

    private Path manifest() throws IOException {
        Path file = dir.resolve("deployment/knative/" + SmokeReport.MANIFEST);
        Files.createDirectories(file.getParent());
        Files.writeString(file, MANIFEST);
        return file;
    }

    @Test
    void theManifestIsPostedAsJsonWithTheToken() throws Exception {
        ManifestUpload.Result result = ManifestUpload.post(url("/api/manifests"), manifest(), "secret-token", Duration.ofSeconds(5));
        assertTrue(result.ok());
        assertEquals(200, result.status());
        Received request = received.get(0);
        assertEquals("POST", request.method());
        assertEquals("/api/manifests", request.path());
        assertEquals("application/json", request.contentType());
        assertEquals("Bearer secret-token", request.authorization());
        assertEquals(MANIFEST, request.body());
    }

    @Test
    void withoutATokenThereIsNoAuthorizationHeader() throws Exception {
        ManifestUpload.post(url("/"), manifest(), null, Duration.ofSeconds(5));
        assertNull(received.get(0).authorization());
    }

    @Test
    void anErrorStatusIsNoSuccessAndItsBodyIsShortened() throws Exception {
        status = 401;
        answer = "unauthorized\n" + "x".repeat(500);
        ManifestUpload.Result result = ManifestUpload.post(url("/"), manifest(), "wrong", Duration.ofSeconds(5));
        assertFalse(result.ok());
        assertEquals(401, result.status());
        assertTrue(result.excerpt().startsWith("unauthorized x"));
        assertTrue(result.excerpt().length() <= 203);
    }

    @Test
    void aRedirectIsNotFollowedSoTheTokenStaysWithTheHost() throws Exception {
        status = 302;
        answer = "";
        location = "http://example.org/steal";
        ManifestUpload.Result result = ManifestUpload.post(url("/"), manifest(), "secret-token", Duration.ofSeconds(5));
        assertEquals(302, result.status());
        assertFalse(result.ok());
        assertEquals(1, received.size());
    }

    @Test
    void aTokenGoesOnlyOverHttpsOrToTheLoopbackAddress() throws Exception {
        assertEquals("https", ManifestUpload.target("https://manifests.example.com/api", true).getScheme());
        assertEquals("localhost", ManifestUpload.target("http://localhost:8080/api", true).getHost());
        assertEquals("127.0.0.1", ManifestUpload.target("http://127.0.0.1/api", true).getHost());
        assertEquals("example.com", ManifestUpload.target("http://example.com/api", false).getHost());
        MojoExecutionException plain = assertThrows(MojoExecutionException.class,
                () -> ManifestUpload.target("http://example.com/api?key=abc", true));
        assertTrue(plain.getMessage().contains("https"));
        assertFalse(plain.getMessage().contains("abc"));
        assertThrows(MojoExecutionException.class, () -> ManifestUpload.target("ftp://example.com/x", false));
        assertThrows(MojoExecutionException.class, () -> ManifestUpload.target("/api/manifests", false));
        assertThrows(MojoExecutionException.class, () -> ManifestUpload.target("https://exa mple.com", false));
    }

    @Test
    void logMessagesShowTheUrlWithoutCredentialsAndQuery() {
        assertEquals("https://example.com:8443/api/manifests",
                ManifestUpload.redacted(URI.create("https://user:pw@example.com:8443/api/manifests?token=abc#x")));
    }

    @Test
    void onlyAnApplicationManifestIsSent() throws Exception {
        Path other = dir.resolve("other.json");
        Files.writeString(other, "{\"name\":\"x\"}");
        assertThrows(MojoExecutionException.class, () -> ManifestUpload.read(other));
        assertEquals("knative", ManifestUpload.read(manifest()).path("target").asText());
    }

    @Test
    void theGoalUploadsTheManifestOfTheBuild() throws Exception {
        manifest();
        ManifestUploadMojo mojo = mojo(url("/api/manifests").toString(), true);
        mojo.execute();
        assertEquals(1, received.size());
        assertEquals(MANIFEST, received.get(0).body());
    }

    @Test
    void aFailedUploadFailsTheBuildOnlyWithFailOnError() throws Exception {
        manifest();
        status = 500;
        mojo(url("/").toString(), false).execute();
        assertEquals(1, received.size());
        MojoFailureException e = assertThrows(MojoFailureException.class, () -> mojo(url("/").toString(), true).execute());
        assertTrue(e.getMessage().contains("HTTP 500"));
    }

    @Test
    void withoutAUrlTheGoalDoesNothingUnlessFailOnErrorIsSet() throws Exception {
        if (System.getenv(ManifestUpload.URL_VARIABLE) != null) {
            return;
        }
        manifest();
        mojo(null, false).execute();
        assertTrue(received.isEmpty());
        assertThrows(MojoFailureException.class, () -> mojo(null, true).execute());
    }

    private ManifestUploadMojo mojo(String url, boolean failOnError) throws Exception {
        ManifestUploadMojo mojo = new ManifestUploadMojo();
        set(mojo, "buildDirectory", dir.toFile());
        set(mojo, "url", url);
        set(mojo, "serverId", "cloudhopper-manifest");
        set(mojo, "failOnError", failOnError);
        set(mojo, "timeout", 5);
        return mojo;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
