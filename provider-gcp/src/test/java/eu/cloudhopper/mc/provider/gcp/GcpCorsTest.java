package eu.cloudhopper.mc.provider.gcp;

/*-
 * #%L
 * provider-gcp - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import eu.cloudhopper.mc.runtime.CorsPolicy;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class GcpCorsTest {

    private static final CorsPolicy POLICY = new CorsPolicy(List.of("https://app.example"), List.of("GET", "POST"),
            List.of(), List.of(), 0, false);

    private final Map<String, String> written = new TreeMap<>();
    private int status;

    private static HttpRequest request(String method, Map<String, String> headers) {
        return (HttpRequest) Proxy.newProxyInstance(HttpRequest.class.getClassLoader(), new Class<?>[] {HttpRequest.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getMethod" -> method;
                    case "getHeaders" -> {
                        Map<String, List<String>> all = new TreeMap<>();
                        headers.forEach((k, v) -> all.put(k, List.of(v)));
                        yield all;
                    }
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private HttpResponse response() {
        return (HttpResponse) Proxy.newProxyInstance(HttpResponse.class.getClassLoader(), new Class<?>[] {HttpResponse.class},
                (proxy, m, args) -> {
                    switch (m.getName()) {
                        case "setStatusCode" -> status = (Integer) args[0];
                        case "appendHeader" -> written.put((String) args[0], (String) args[1]);
                        default -> throw new UnsupportedOperationException(m.getName());
                    }
                    return null;
                });
    }

    @Test
    void aPreflightIsAnsweredWithoutTheFunction() {
        assertTrue(GcpCloudFunctionRequestHandler.cors(request("OPTIONS", Map.of("Origin", "https://app.example",
                "Access-Control-Request-Method", "POST")), response(), POLICY));
        assertEquals(204, status);
        assertEquals("https://app.example", written.get("Access-Control-Allow-Origin"));
        assertEquals("GET,POST", written.get("Access-Control-Allow-Methods"));
    }

    @Test
    void aPreflightWithoutAPolicyGetsNoPermission() {
        assertTrue(GcpCloudFunctionRequestHandler.cors(request("OPTIONS", Map.of("origin", "https://app.example",
                "access-control-request-method", "GET")), response(), null));
        assertEquals(204, status);
        assertTrue(written.isEmpty());
    }

    @Test
    void aRequestGetsTheHeadersOfItsOrigin() {
        assertFalse(GcpCloudFunctionRequestHandler.cors(request("GET", Map.of("origin", "https://app.example")), response(), POLICY));
        assertEquals("https://app.example", written.get("Access-Control-Allow-Origin"));
        written.clear();
        assertFalse(GcpCloudFunctionRequestHandler.cors(request("GET", Map.of("Origin", "https://evil.example")), response(), POLICY));
        assertTrue(written.isEmpty());
    }
}
