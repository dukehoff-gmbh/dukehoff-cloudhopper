package eu.cloudhopper.mc.runtime;

/*-
 * #%L
 * Cloudhopper: Deployment Configuration API - a library from the "Cloudhopper" project.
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CorsPolicyTest {

    private static CorsPolicy policy(Map<String, String> variables) {
        return CorsPolicy.from(variables::get).orElseThrow();
    }

    @Test
    void withoutOriginsThereIsNoPolicy() {
        assertEquals(Optional.empty(), CorsPolicy.from(Map.<String, String>of()::get));
    }

    @Test
    void aPreflightFromAnAllowedOriginIsAnswered() {
        CorsPolicy cors = policy(Map.of("CLOUDHOPPER_CORS_ALLOW_ORIGINS", "https://app.example, https://admin.example",
                "CLOUDHOPPER_CORS_ALLOW_METHODS", "GET,POST", "CLOUDHOPPER_CORS_MAX_AGE", "600"));
        Map<String, String> preflight = Map.of("origin", "https://app.example",
                "access-control-request-method", "POST", "access-control-request-headers", "content-type, x-trace");
        assertTrue(CorsPolicy.isPreflight("OPTIONS", preflight));
        assertEquals(Map.of("Access-Control-Allow-Origin", "https://app.example", "Vary", "Origin",
                "Access-Control-Allow-Methods", "GET,POST", "Access-Control-Allow-Headers", "content-type, x-trace",
                "Access-Control-Max-Age", "600"), cors.preflightHeaders(preflight));
    }

    @Test
    void aPreflightFromAnotherOriginOrForAnotherMethodGetsNoPermission() {
        CorsPolicy cors = policy(Map.of("CLOUDHOPPER_CORS_ALLOW_ORIGINS", "https://app.example",
                "CLOUDHOPPER_CORS_ALLOW_METHODS", "GET", "CLOUDHOPPER_CORS_ALLOW_HEADERS", "content-type"));
        assertEquals(Map.of("Vary", "Origin"), cors.preflightHeaders(Map.of("Origin", "https://evil.example",
                "Access-Control-Request-Method", "GET")));
        assertEquals(Map.of("Vary", "Origin"), cors.preflightHeaders(Map.of("Origin", "https://app.example",
                "Access-Control-Request-Method", "DELETE")));
        assertEquals(Map.of("Vary", "Origin"), cors.preflightHeaders(Map.of("Origin", "https://app.example",
                "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "authorization")));
        assertEquals(Map.of(), cors.responseHeaders("https://evil.example"));
        assertEquals(Map.of(), cors.responseHeaders(null));
    }

    @Test
    void anyOriginIsAStarUnlessCredentialsAreAllowed() {
        assertEquals(Map.of("Access-Control-Allow-Origin", "*", "Access-Control-Expose-Headers", "Location,ETag"),
                policy(Map.of("CLOUDHOPPER_CORS_ALLOW_ORIGINS", "*", "CLOUDHOPPER_CORS_EXPOSE_HEADERS", "Location, ETag"))
                        .responseHeaders("https://app.example"));
        assertEquals(Map.of("Access-Control-Allow-Origin", "https://app.example", "Vary", "Origin",
                "Access-Control-Allow-Credentials", "true"),
                policy(Map.of("CLOUDHOPPER_CORS_ALLOW_ORIGINS", "*", "CLOUDHOPPER_CORS_ALLOW_CREDENTIALS", "true"))
                        .responseHeaders("https://app.example"));
    }

    @Test
    void onlyAnOptionsRequestWithOriginAndRequestedMethodIsAPreflight() {
        assertTrue(!CorsPolicy.isPreflight("OPTIONS", Map.of("Origin", "https://app.example")));
        assertTrue(!CorsPolicy.isPreflight("GET", Map.of("Origin", "https://app.example", "Access-Control-Request-Method", "GET")));
    }
}
