package eu.cloudhopper.mc.provider.springboot.push;

/*-
 * #%L
 * provider-springboot - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushChannels;
import eu.cloudhopper.mc.runtime.PushEvent;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.PushTicket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "cloudhopper.push.key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class PushAutoConfigurationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A connect and disconnect function of the channel "games". */
    static class Presence implements EventEndpoint {

        final BlockingQueue<PushEvent> events = new LinkedBlockingQueue<>();

        @Override
        public String functionId() {
            return "presence";
        }

        @Override
        public EventSource source() {
            return EventSource.PUSH;
        }

        @Override
        public String name() {
            return "games";
        }

        @Override
        public void deliver(String body, Map<String, String> headers, int deliveryAttempt) {
            events.add(MAPPER.readValue(body, PushEvent.class));
        }
    }

    record Game(String id, int moves) {
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {

        @Bean
        Presence presence() {
            return new Presence();
        }
    }

    /** Collects the text messages of a connection. */
    static final class Client implements WebSocket.Listener {

        final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        WebSocket socket;

        static Client connect(String url) throws Exception {
            Client client = new Client();
            client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create(url), client).get(10, TimeUnit.SECONDS);
            return client;
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            messages.add(MAPPER.readTree(data.toString()));
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        JsonNode next() throws InterruptedException {
            JsonNode message = messages.poll(10, TimeUnit.SECONDS);
            assertTrue(message != null, "no message within 10 seconds");
            return message;
        }
    }

    @Autowired
    Presence presence;

    @Autowired
    PushHub hub;

    @LocalServerPort
    int port;

    @Test
    void browsersReceiveTheMessagesOfTheirTopicsAndConnectsAreReported() throws Exception {
        PushChannel<Game> games = PushChannels.channel("games");
        // outside an HTTP request the ticket needs cloudhopper.push.url
        PushException outside = assertThrows(PushException.class, () -> games.ticket("alice", "game-1"));
        assertTrue(outside.getMessage().contains("set cloudhopper.push.url"), outside.getMessage());

        PushTicket alicesTicket = ticket(games, "alice", "game-1");
        long now = Instant.now().getEpochSecond();
        assertTrue(alicesTicket.getExpiresAt() > now && alicesTicket.getExpiresAt() <= now + 120);
        Client alice = Client.connect(alicesTicket.getUrl());
        PushEvent connected = presence.events.poll(10, TimeUnit.SECONDS);
        assertEquals(PushEvent.Type.CONNECTED, connected.getType());
        assertEquals("games", connected.getChannel());
        assertEquals("alice", connected.getSubject());
        assertEquals(List.of("game-1"), connected.getTopics());

        Client bob = Client.connect(ticket(games, "bob", "game-2").getUrl());
        assertEquals("bob", presence.events.poll(10, TimeUnit.SECONDS).getSubject());

        games.send("game-2", 3, new Game("2", 1));
        games.send("game-1", 7, new Game("1", 4));
        JsonNode message = alice.next();
        assertEquals("game-1", message.get("topic").asString());
        assertEquals(7, message.get("version").asLong());
        assertEquals("1", message.get("data").get("id").asString());
        assertEquals(4, message.get("data").get("moves").asInt());
        assertEquals("game-2", bob.next().get("topic").asString());
        assertNull(alice.messages.poll(200, TimeUnit.MILLISECONDS), "alice received a message of game-2");

        bob.socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(10, TimeUnit.SECONDS);
        PushEvent disconnected = presence.events.poll(10, TimeUnit.SECONDS);
        assertEquals(PushEvent.Type.DISCONNECTED, disconnected.getType());
        assertEquals("bob", disconnected.getSubject());
        assertEquals(1, hub.size());
        alice.socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(10, TimeUnit.SECONDS);
    }

    @Test
    void connectionsWithoutAValidTokenAreRefused() throws Exception {
        PushTicket ticket = ticket(PushChannels.channel("games"), "mallory", "game-1");
        String url = ticket.getUrl();
        for (String refused : List.of(url.substring(0, url.length() - 2) + "xx",
                url.replace("/games?", "/chat?"),
                url.substring(0, url.indexOf('?')))) {
            ExecutionException e = assertThrows(ExecutionException.class, () -> Client.connect(refused));
            assertEquals(401, ((java.net.http.WebSocketHandshakeException) e.getCause()).getResponse().statusCode());
        }
    }

    /** A ticket as an HTTP function hands it out: with the URL of the request. */
    private PushTicket ticket(PushChannel<?> channel, String subject, String topic) {
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setScheme("http");
        request.addHeader("Host", "localhost:" + port);
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            return channel.ticket(subject, topic);
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }
}
