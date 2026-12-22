package eu.cloudhopper.mc.test.tck.core;

/*-
 * #%L
 * test-tck-core - a library from the "Cloudhopper" project.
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
import com.fasterxml.jackson.databind.ObjectMapper;
import eu.cloudhopper.mc.annotations.EventTrigger;
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.Push;
import eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TckIssuer;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Assert;

/**
 * Push to browsers: an authenticated HTTP function hands out a ticket for the topic of a room,
 * a WebSocket client connects with it and receives what another function sends to the room, in
 * the envelope {@code {topic, version, data}}, but nothing sent to another room. A connection
 * receives every message sent after its WebSocket handshake. The connect and disconnect function
 * reports each connection to its room. A ticket with a changed token is refused.
 */
public class PushCompatibilityTest implements CapabilityAwareTest {

    private static final String WATCH = "pushWatch";
    private static final String SEND = "pushSend";
    /** Covers a cold start of the functions or the WebSocket endpoint behind the platform's gateway. */
    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public void run(TestContext context) throws Exception {
        String room = "r" + UUID.randomUUID().toString().substring(0, 8);
        String otherRoom = room + "x";

        HttpClientHelper.HttpResponse anonymous = HttpClientHelper.postBytes(watchUrl(context, room), new byte[0],
                Map.of("Content-Type", "application/json"));
        Assert.assertEquals("ticket without token: " + anonymous.getBody(), 401, anonymous.getStatusCode());

        JsonNode aliceTicket = ticket(context, room, "alice");
        Assert.assertTrue("ticket URL: " + scheme(aliceTicket), scheme(aliceTicket).equals("wss")
                || scheme(aliceTicket).equals("ws"));
        long expiresAt = aliceTicket.get("expiresAt").asLong();
        long now = Instant.now().getEpochSecond();
        Assert.assertTrue("expiresAt " + expiresAt + " is not in the next hour", expiresAt > now && expiresAt <= now + 3600);

        Client alice = Client.connect("alice", aliceTicket.get("url").asText());
        Client bob = null;
        Client carol = null;
        try {
            // a connection receives what is sent after its handshake: no wait for its own connect event,
            // which some platforms cannot deliver to the connection that is still connecting (AWS $connect)
            bob = Client.connect("bob", ticket(context, room, "bob").get("url").asText());
            alice.await(room, "CONNECTED:bob");

            carol = Client.connect("carol", ticket(context, otherRoom, "carol").get("url").asText());

            send(context, room, 5, "hello room");
            JsonNode toAlice = alice.await(room, "hello room");
            Assert.assertEquals(5, toAlice.get("version").asLong());
            JsonNode toBob = bob.await(room, "hello room");
            Assert.assertEquals(5, toBob.get("version").asLong());

            send(context, otherRoom, 6, "hello other room");
            carol.await(otherRoom, "hello other room");
            // carol has received it, so the channel has delivered it to every connection of the topic
            send(context, room, 7, "after the other room");
            alice.await(room, "after the other room");
            alice.assertNotReceived("hello other room");
            alice.assertNotReceived("CONNECTED:carol");

            bob.close();
            alice.await(room, "DISCONNECTED:bob");
            bob = null;

            String tampered = tamper(ticket(context, room, "mallory").get("url").asText());
            Assert.assertFalse("a ticket with a changed token was accepted", Client.opens(tampered));
        } finally {
            alice.close();
            if (bob != null) {
                bob.close();
            }
            if (carol != null) {
                carol.close();
            }
        }
    }

    private static URI watchUrl(TestContext context, String room) throws Exception {
        return new URI(context.getHttpUrl(WATCH).replace("{room}", room));
    }

    private static JsonNode ticket(TestContext context, String room, String subject) throws Exception {
        String token = TckIssuer.token(context.getAuthIssuer(), TckIssuer.AUDIENCE, Instant.now().plusSeconds(300),
                Map.of("sub", "\"" + subject + "\"", "scope", "\"tck:read\""));
        Instant asked = Instant.now();
        HttpClientHelper.HttpResponse response = HttpClientHelper.postBytes(watchUrl(context, room), new byte[0],
                Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"));
        // the body of a ticket contains the token: log only the status
        System.out.println("🎫 ticket for " + subject + " in " + room + ": " + response.getStatusCode());
        if (response.getStatusCode() != 200) {
            System.out.println("📩 " + response.getBody());
            printLogs(context, asked);
        }
        Assert.assertEquals("ticket for " + subject, 200, response.getStatusCode());
        JsonNode ticket = MAPPER.readTree(response.getBody());
        Assert.assertTrue("ticket without url", ticket.hasNonNull("url"));
        return ticket;
    }

    /** The log of the function that hands out the tickets, for a ticket it refused. */
    private static void printLogs(TestContext context, Instant since) throws InterruptedException {
        // log ingestion takes a while on every platform
        Thread.sleep(20_000);
        try {
            System.out.println("📜 Logs of " + WATCH + ":");
            context.fetchLogs(WATCH.toLowerCase(Locale.ROOT), since).forEach(System.out::println);
        } catch (RuntimeException e) {
            System.out.println("📜 No logs of " + WATCH + ": " + e);
        }
    }

    private static String scheme(JsonNode ticket) {
        return URI.create(ticket.get("url").asText()).getScheme();
    }

    private static void send(TestContext context, String room, long version, String text) throws Exception {
        URI url = new URI(context.getHttpUrl(SEND).replace("{room}", room) + "?version=" + version);
        HttpClientHelper.HttpResponse response = HttpClientHelper.post(url,
                MAPPER.writeValueAsString(Map.of("text", text)));
        System.out.println("📤 " + text + " to " + room + ": " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals("send to " + room + ": " + response.getBody(), 200, response.getStatusCode());
    }

    /**
     * The URL with one character in the middle of the token's signature changed. Not the last
     * character: its unused low bits do not change the decoded bytes.
     */
    private static String tamper(String url) {
        int at = url.length() - 10;
        char c = url.charAt(at);
        return url.substring(0, at) + (c == 'A' ? 'B' : 'A') + url.substring(at + 1);
    }

    /** A WebSocket client that collects the messages it receives. */
    private static final class Client implements WebSocket.Listener {

        private final String name;
        private final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
        private final List<JsonNode> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket;

        private Client(String name) {
            this.name = name;
        }

        static Client connect(String name, String url) throws Exception {
            Client client = new Client(name);
            client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .connectTimeout(WAIT)
                    .buildAsync(URI.create(url), client)
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
            System.out.println("🔌 " + name + " connected");
            return client;
        }

        /** Whether the WebSocket handshake succeeds; closes the connection if it does. */
        static boolean opens(String url) {
            try {
                connect("tampered", url).close();
                return true;
            } catch (Exception e) {
                System.out.println("🚫 refused as expected: " + e);
                return false;
            }
        }

        /** Waits for a message to the topic whose data has the given text; returns its envelope. */
        JsonNode await(String room, String text) throws Exception {
            String topic = "room-" + room;
            for (JsonNode message : seen) {
                if (matches(message, topic, text)) {
                    return message;
                }
            }
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                JsonNode message = received.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (message != null && matches(message, topic, text)) {
                    return message;
                }
            }
            throw new AssertionError(name + " did not receive '" + text + "' on " + topic + " within " + WAIT
                    + "; received " + seen);
        }

        void assertNotReceived(String text) {
            for (JsonNode message : seen) {
                Assert.assertNotEquals(name + " received a message of another topic: " + message,
                        text, message.path("data").path("text").asText());
            }
        }

        private static boolean matches(JsonNode message, String topic, String text) {
            return topic.equals(message.path("topic").asText()) && text.equals(message.path("data").path("text").asText());
        }

        void close() {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                socket.abort();
            }
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                String text = partial.toString();
                partial.setLength(0);
                System.out.println("📨 " + name + ": " + text);
                try {
                    JsonNode message = MAPPER.readTree(text.getBytes(StandardCharsets.UTF_8));
                    seen.add(message);
                    received.add(message);
                } catch (Exception e) {
                    System.out.println("⚠️ " + name + " received no JSON: " + e);
                }
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(PUSH);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(
                new RequiredFeature(Push.class.getName(), List.of(Push.PushAttribute.NAME)),
                new RequiredFeature(EventTrigger.class.getName(),
                        List.of(EventTrigger.EventTriggerAttribute.SOURCE, EventTrigger.EventTriggerAttribute.NAME)),
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD, HttpTrigger.HttpTriggerAttribute.PATH,
                                HttpTrigger.HttpTriggerAttribute.AUTHENTICATED, HttpTrigger.HttpTriggerAttribute.SCOPES)),
                new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)));
    }
}
