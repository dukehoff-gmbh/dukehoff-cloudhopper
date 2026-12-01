/*-
 * #%L
 * cloudhopper-smoke - a library from the "Cloudhopper" project.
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
package eu.cloudhopper.mc.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeClientTest {

    /** A result type of a function. */
    public record Order(String id, String item) {
    }

    /** What the annotation processor generates, written by hand. */
    static final class ShopClient extends SmokeClient {

        ShopClient(String url) {
            super(url);
        }

        SmokeResponse<Order> getOrder(String id, Optional<String> currency, String tenant) {
            Map<String, Object> path = new LinkedHashMap<>();
            path.put("id", id);
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("currency", currency);
            Map<String, Object> headers = new LinkedHashMap<>();
            headers.put("X-Tenant", tenant);
            return call("getorder", "GET", "/orders/{id}", path, query, headers, false, null, new TypeReference<Order>() {
            });
        }

        SmokeResponse<Order> createOrder(Object body) {
            return call("createorder", "POST", "/orders", Map.of(), Map.of(), Map.of(), true, body,
                    new TypeReference<Order>() {
                    });
        }

        SmokeResponse<String> report() {
            return call("report", "GET", "/report", Map.of(), Map.of(), Map.of(), false, null, new TypeReference<String>() {
            });
        }

        SmokeResponse<Order> reportAsOrder() {
            return call("report", "GET", "/report", Map.of(), Map.of(), Map.of(), false, null, new TypeReference<Order>() {
            });
        }

        SmokeResponse<Void> cleanup(String target) {
            requireDirectEndpoints(target, "The schedule of function cleanup");
            return call("cleanup", "POST", "/schedules/cleanup", Map.of(), Map.of(), Map.of(), false, null,
                    new TypeReference<Void>() {
                    });
        }
    }

    @TempDir
    Path dir;

    private HttpServer server;
    private ShopClient client;
    private String lastRequest;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastRequest = exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery())
                    + " " + exchange.getRequestHeaders().getFirst("Content-Type") + " "
                    + exchange.getRequestHeaders().getFirst("X-Tenant") + " "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " " + body;
            String path = exchange.getRequestURI().getPath();
            String answer;
            int status;
            if (path.startsWith("/orders/")) {
                status = path.endsWith("/missing") ? 404 : 200;
                answer = status == 404 ? "{\"error\":\"not found\"}" : "{\"id\":\"" + path.substring(8) + "\",\"item\":\"book\",\"extra\":1}";
            } else if (path.equals("/orders")) {
                status = 201;
                answer = "{\"id\":\"1\",\"item\":\"pen\"}";
            } else if (path.equals("/report")) {
                status = 200;
                answer = "a;b\n1;2";
            } else {
                status = 204;
                answer = "";
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        client = new ShopClient("http://127.0.0.1:" + server.getAddress().getPort());
        System.setProperty("cloudhopper.smoke.results", dir.resolve("results.json").toString());
        SmokeRecorder.reset();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        System.clearProperty("cloudhopper.smoke.results");
        SmokeRecorder.reset();
    }

    @Test
    void sendsPathQueryAndHeaderParametersAndReadsTheResult() {
        client.defaultHeader("Authorization", "Bearer t");
        SmokeResponse<Order> response = client.getOrder("a b/c", Optional.of("EUR"), "acme").assertOk().assertStatus(200);
        assertEquals("GET /orders/a%20b%2Fc?currency=EUR null acme Bearer t ", lastRequest);
        assertEquals(new Order("a b/c", "book"), response.body());
        assertEquals("getorder", response.functionId());
    }

    @Test
    void leavesOutEmptyOptionalsAndNulls() {
        client.getOrder("1", Optional.empty(), null);
        assertEquals("GET /orders/1 null null null ", lastRequest);
    }

    @Test
    void sendsTheBodyAsJsonAndAStringAsItIs() {
        assertEquals(new Order("1", "pen"), client.createOrder(new Order(null, "pen")).assertStatus(201).body());
        assertEquals("POST /orders application/json null null {\"id\":null,\"item\":\"pen\"}", lastRequest);
        client.createOrder("raw text");
        assertEquals("POST /orders text/plain; charset=utf-8 null null raw text", lastRequest);
    }

    @Test
    void aStringResultThatIsNotJsonIsReturnedAsItIs() {
        assertEquals("a;b\n1;2", client.report().body());
    }

    @Test
    void anUnexpectedStatusFailsWithRequestAndAnswer() {
        AssertionError e = assertThrows(AssertionError.class, () -> client.getOrder("missing", null, null).assertOk());
        assertEquals("GET /orders/missing → 404: {\"error\":\"not found\"}: expected a 2xx status", e.getMessage());
        e = assertThrows(AssertionError.class, () -> client.getOrder("1", null, null).assertStatus(201));
        assertTrue(e.getMessage().endsWith("expected status 201"), e.getMessage());
    }

    @Test
    void aResultOfTheWrongTypeFails() {
        AssertionError e = assertThrows(AssertionError.class, () -> client.reportAsOrder().body());
        assertTrue(e.getMessage().startsWith("GET /report → 200: a;b"), e.getMessage());
        assertTrue(e.getMessage().contains("is not a"), e.getMessage());
    }

    @Test
    void anEmptyBodyIsNull() {
        assertNull(client.cleanup("knative").assertStatus(204).body());
    }

    @Test
    void schedulesHaveNoEndpointOnCloudTargets() {
        UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> client.cleanup("aws-terraform"));
        assertTrue(e.getMessage().contains("no HTTP endpoint on aws-terraform"), e.getMessage());
    }

    @Test
    void aMissingPathParameterFails() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> client.getOrder(null, null, null));
        assertTrue(e.getMessage().contains("no value for the path parameter id"), e.getMessage());
    }

    @Test
    void aFunctionCanHaveABaseUrlOfItsOwn() {
        ShopClient unreachable = new ShopClient("http://127.0.0.1:1");
        System.setProperty("cloudhopper.smoke.url.getorder", "http://127.0.0.1:" + server.getAddress().getPort());
        try {
            assertEquals("book", unreachable.getOrder("1", null, null).assertOk().body().item());
        } finally {
            System.clearProperty("cloudhopper.smoke.url.getorder");
        }
    }

    @Test
    void noBaseUrlTellsHowToSetIt() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new ShopClient(null).baseUrl());
        assertTrue(e.getMessage().contains("-Dcloudhopper.smoke.url"), e.getMessage());
    }

    @Test
    void noConnectionIsAnAssertionError() {
        ShopClient closed = new ShopClient("http://127.0.0.1:" + server.getAddress().getPort());
        closed.report(); // the application answered once: no waiting for the start
        server.stop(0);
        AssertionError e = assertThrows(AssertionError.class, closed::report);
        assertTrue(e.getMessage().startsWith("GET /report: no connection to"), e.getMessage());
    }

    @Test
    void recordsTheCallsOfEachTestAndWritesTheResults() throws Exception {
        SmokeRecorder.started("OrderSmokeIT.create");
        client.createOrder(new Order(null, "pen"));
        SmokeRecorder.finished("OrderSmokeIT.create", "passed", null);
        SmokeRecorder.started("OrderSmokeIT.missing");
        client.getOrder("missing", null, null);
        SmokeRecorder.finished("OrderSmokeIT.missing", "failed", "expected a 2xx status");

        JsonNode results = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(dir.resolve("results.json")));
        assertEquals(List.of("OrderSmokeIT.create:passed:createorder:201", "OrderSmokeIT.missing:failed:getorder:404"),
                results.path("tests").valueStream().map(t -> t.path("test").asText() + ":" + t.path("result").asText() + ":"
                        + t.path("calls").get(0).path("function").asText() + ":" + t.path("calls").get(0).path("status").asInt())
                        .toList());
        assertEquals("expected a 2xx status", results.path("tests").get(1).path("message").asText());
    }
}
