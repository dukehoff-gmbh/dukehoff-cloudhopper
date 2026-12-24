package eu.cloudhopper.mc.runtime;

/*-
 * #%L
 * deployment-config-api - a library from the "Cloudhopper" project.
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class InternalCallsTest {

    private static final String SERVICE = "https://app-123456.europe-west1.run.app";
    private static final String CALLER = "trigger@project.iam.gserviceaccount.com";

    private static KeyPair rsa;
    private static HttpServer server;
    private static String issuer;

    @BeforeAll
    static void issuer() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        rsa = generator.generateKeyPair();
        String jwks = "{\"keys\":[" + JwtVerifierTest.rsaJwk("g1", (RSAPublicKey) rsa.getPublic()) + "]}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/.well-known/openid-configuration", exchange -> {
            byte[] body = ("{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/keys\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/keys", exchange -> {
            byte[] body = jwks.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @AfterEach
    void reset() {
        InternalCalls.reset();
        System.clearProperty(InternalCalls.ISSUER);
        System.clearProperty(InternalCalls.AUDIENCES);
        System.clearProperty(InternalCalls.CALLERS);
    }

    private static void configure() {
        System.setProperty(InternalCalls.ISSUER, issuer);
        System.setProperty(InternalCalls.AUDIENCES, SERVICE + ",https://app-*.a.run.app");
        System.setProperty(InternalCalls.CALLERS, CALLER);
    }

    private static String token(String aud, String email, boolean verified) throws Exception {
        String payload = "{\"iss\":\"" + issuer + "\",\"aud\":\"" + aud + "\",\"sub\":\"1\",\"email\":\"" + email
                + "\",\"email_verified\":" + verified + ",\"exp\":" + Instant.now().plusSeconds(300).getEpochSecond() + "}";
        return "Bearer " + JwtVerifierTest.sign("{\"alg\":\"RS256\",\"kid\":\"g1\",\"typ\":\"JWT\"}", payload,
                "SHA256withRSA", rsa.getPrivate());
    }

    private static int status(String authorization) {
        Map<String, String> headers = authorization == null ? Map.of() : Map.of("Authorization", authorization);
        return assertThrows(HttpStatusException.class, () -> InternalCalls.check(headers)).getStatus();
    }

    @Test
    void withoutAnIssuerEveryCallerIsAccepted() {
        assertFalse(InternalCalls.checked());
        assertDoesNotThrow(() -> InternalCalls.check(Map.of()));
    }

    @Test
    void theTriggersTokenIsAccepted() throws Exception {
        configure();
        assertTrue(InternalCalls.checked());
        assertDoesNotThrow(() -> InternalCalls.check(Map.of("Authorization", token(SERVICE, CALLER, true))));
        // a token for a path of the service, and one for its other address
        assertDoesNotThrow(() -> InternalCalls.check(Map.of("Authorization", token(SERVICE + "/events/f", CALLER, true))));
        assertDoesNotThrow(() -> InternalCalls.check(Map.of("Authorization", token("https://app-x7a2b-ew.a.run.app", CALLER, true))));
    }

    @Test
    void otherCallersAndTokensAreRefused() throws Exception {
        configure();
        assertEquals(401, status(null));
        assertEquals(403, status("Basic abc"));
        assertEquals(403, status(token(SERVICE, "someone@example.com", true)));
        assertEquals(403, status(token(SERVICE, CALLER, false)));
        assertEquals(403, status(token("https://other-123456.europe-west1.run.app", CALLER, true)));
        assertEquals(403, status(token("https://app-x.evil.example", CALLER, true)));
        assertEquals(403, status(token(SERVICE, CALLER, true).replace("Bearer ", "Bearer x")));
    }

    @Test
    void wildcardsMatchWithinOneLabel() {
        List<Pattern> patterns = InternalCalls.audiencePatterns("https://app-*.a.run.app, https://exact.example/path");
        assertTrue(InternalCalls.audienceMatches(patterns, "https://app-abc-ew.a.run.app"));
        assertTrue(InternalCalls.audienceMatches(patterns, "https://EXACT.example/other"));
        assertFalse(InternalCalls.audienceMatches(patterns, "https://app-a.b.a.run.app"));
        assertFalse(InternalCalls.audienceMatches(patterns, "http://app-abc.a.run.app"));
        assertFalse(InternalCalls.audienceMatches(patterns, "not a url"));
    }
}
