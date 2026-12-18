package eu.cloudhopper.mc.push.gateway;

/*-
 * #%L
 * push-gateway - a library from the "Cloudhopper" project.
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

import com.sun.net.httpserver.HttpServer;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PushGatewayTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    /** The calls the function stub received: the headers and the body. */
    private static final BlockingQueue<Map<String, String>> CALLS = new LinkedBlockingQueue<>();
    private static final HttpServer FUNCTION = function();

    @LocalServerPort
    int port;

    @TestConfiguration
    static class Tokens {
        @Bean
        @Primary
        IdTokens testIdTokens() {
            return audience -> "id-token-for-" + audience;
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("cloudhopper.push.key", () -> Base64.getEncoder().encodeToString(KEY));
        registry.add("cloudhopper.push.events", () -> "{\"chat\": [\"http://localhost:"
                + FUNCTION.getAddress().getPort() + "/presence\"]}");
    }

    @AfterAll
    static void stop() {
        FUNCTION.stop(0);
    }

    @Test
    void connectsReportsAndDeliversSignedMessages() throws Exception {
        long expiresAt = Instant.now().plusSeconds(60).getEpochSecond();
        String ticket = PushTokens.issue(KEY, "chat", "alice", List.of("room-1"), expiresAt);
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/cloudhopper/push/chat?token=" + ticket),
                        new WebSocket.Listener() {
                            @Override
                            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                                received.add(data.toString());
                                webSocket.request(1);
                                return null;
                            }
                        })
                .get(10, TimeUnit.SECONDS);

        Map<String, String> call = CALLS.poll(10, TimeUnit.SECONDS);
        assertEquals("Bearer id-token-for-http://localhost:" + FUNCTION.getAddress().getPort() + "/presence",
                call.get("authorization"));
        assertEquals("eu.cloudhopper.push.v1.event", call.get("ce-type"));
        assertTrue(call.get("body").contains("\"type\":\"CONNECTED\""), call.get("body"));
        assertTrue(call.get("body").contains("\"subject\":\"alice\""), call.get("body"));

        byte[] message = "{\"topic\":\"room-1\",\"version\":3,\"data\":{\"text\":\"hi\"}}".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, post(PushTokens.issueMessage(KEY, "chat", "room-1", message, expiresAt), message).statusCode());
        assertEquals(new String(message, StandardCharsets.UTF_8), received.poll(10, TimeUnit.SECONDS));

        // a ticket of a browser cannot send, nor a message token for another message
        assertEquals(401, post(ticket, message).statusCode());
        assertEquals(401, post(PushTokens.issueMessage(KEY, "chat", "room-1", "{}".getBytes(StandardCharsets.UTF_8),
                expiresAt), message).statusCode());
        assertEquals(401, post(null, message).statusCode());

        socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(10, TimeUnit.SECONDS);
        assertTrue(CALLS.poll(10, TimeUnit.SECONDS).get("body").contains("\"type\":\"DISCONNECTED\""));
    }

    private HttpResponse<String> post(String token, byte[] message) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/cloudhopper/push-messages/chat")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(message));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer function() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/presence", exchange -> {
                Map<String, String> call = new java.util.HashMap<>();
                exchange.getRequestHeaders().forEach((name, values) -> call.put(name.toLowerCase(), values.get(0)));
                call.put("body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(call);
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
