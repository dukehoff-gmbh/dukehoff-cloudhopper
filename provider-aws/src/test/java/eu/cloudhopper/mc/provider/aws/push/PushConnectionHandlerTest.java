package eu.cloudhopper.mc.provider.aws.push;


/*-
 * #%L
 * provider-aws - a library from the "Cloudhopper" project.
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

import com.fasterxml.jackson.databind.JsonNode;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PushConnectionHandlerTest {

    private static final byte[] KEY = new byte[32];
    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String PRESENCE = "arn:aws:lambda:eu-central-1:123456789012:function:presence:live";

    private static Map<String, Object> connect(String channel, String token) {
        return Map.of("requestContext", Map.of("routeKey", "$connect", "eventType", "CONNECT", "connectionId", "abc="),
                "queryStringParameters", Map.of("channel", channel, "token", token));
    }

    private static PushConnectionHandler handler(FakeAwsApi api) {
        return new PushConnectionHandler(api, CLOCK,
                new PushConnectionHandler.Settings("shop-push", Map.of("games", List.of(PRESENCE)), KEY));
    }

    @Test
    void aValidTicketStoresTheConnectionAndReportsIt() throws Exception {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> call.service().equals("lambda")
                ? new FakeAwsApi.Answer(202, "") : new FakeAwsApi.Answer(200, "{}"));
        String token = PushTokens.issue(KEY, "games", "alice", List.of("game-1", "game-2"), NOW.getEpochSecond() + 60);

        assertEquals(Map.of("statusCode", 200), handler(api).handleRequest(connect("games", token), null));

        FakeAwsApi.Call write = api.calls("dynamodb").get(0);
        assertEquals("BatchWriteItem", write.target());
        List<String> keys = new ArrayList<>();
        write.json().path("RequestItems").path("shop-push").forEach(r -> keys.add(
                r.path("PutRequest").path("Item").path("pk").path("S").asText() + " "
                        + r.path("PutRequest").path("Item").path("sk").path("S").asText()));
        assertEquals(List.of("t#games/game-1 abc=", "t#games/game-2 abc=", "c#abc= c"), keys);
        JsonNode connection = write.json().path("RequestItems").path("shop-push").get(2).path("PutRequest").path("Item");
        assertEquals("alice", connection.path("subject").path("S").asText());
        assertEquals(Long.toString(NOW.getEpochSecond() + PushConnections.LIFETIME.toSeconds()),
                connection.path("ttl").path("N").asText());

        FakeAwsApi.Call invoke = api.calls("lambda").get(0);
        assertEquals("/2015-03-31/functions/" + AwsApi.encode(PRESENCE) + "/invocations", invoke.uri().getRawPath());
        assertEquals("Event", invoke.headers().get("X-Amz-Invocation-Type"));
        JsonNode event = invoke.json();
        assertEquals("CONNECTED", event.path("type").asText());
        assertEquals("abc=", event.path("connectionId").asText());
        assertEquals("alice", event.path("subject").asText());
        assertEquals("[\"game-1\",\"game-2\"]", event.path("topics").toString());
    }

    @Test
    void anInvalidTicketIsRefusedBeforeAnythingIsStored() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> new FakeAwsApi.Answer(200, "{}"));
        String expired = PushTokens.issue(KEY, "games", "alice", List.of("game-1"), NOW.getEpochSecond() - 1);
        String otherChannel = PushTokens.issue(KEY, "chat", "alice", List.of("game-1"), NOW.getEpochSecond() + 60);
        String otherKey = PushTokens.issue(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19,
            20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32}, "games", "alice", List.of("game-1"),
                NOW.getEpochSecond() + 60);

        for (String token : List.of(expired, otherChannel, otherKey, "nonsense")) {
            assertEquals(Map.of("statusCode", 401), handler(api).handleRequest(connect("games", token), null), token);
        }
        assertEquals(Map.of("statusCode", 401), handler(api).handleRequest(Map.of("requestContext",
                Map.of("eventType", "CONNECT", "connectionId", "abc=")), null));
        assertTrue(api.calls.isEmpty(), api.calls.toString());
    }

    @Test
    void aDisconnectRemovesTheConnectionAndReportsIt() {
        String item = """
                {"Item": {"pk": {"S": "c#abc="}, "sk": {"S": "c"}, "at": {"N": "1"}, "ttl": {"N": "2"},
                  "channel": {"S": "games"}, "subject": {"S": "bob"}, "topics": {"L": [{"S": "game-1"}]}}}
                """;
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> switch (call.target()) {
            case "GetItem" -> new FakeAwsApi.Answer(200, item);
            case "" -> new FakeAwsApi.Answer(202, "");
            default -> new FakeAwsApi.Answer(200, "{}");
        });

        Object result = handler(api).handleRequest(Map.of("requestContext",
                Map.of("routeKey", "$disconnect", "eventType", "DISCONNECT", "connectionId", "abc=")), null);

        assertEquals(Map.of("statusCode", 200), result);
        FakeAwsApi.Call delete = api.calls("dynamodb").get(1);
        assertEquals("BatchWriteItem", delete.target());
        assertEquals(2, delete.json().path("RequestItems").path("shop-push").size());
        assertEquals("t#games/game-1", delete.json().path("RequestItems").path("shop-push").get(0)
                .path("DeleteRequest").path("Key").path("pk").path("S").asText());
        JsonNode event = api.calls("lambda").get(0).json();
        assertEquals("DISCONNECTED", event.path("type").asText());
        assertEquals("bob", event.path("subject").asText());
    }

    @Test
    void aDisconnectOfAnUnknownConnectionReportsNothing() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> new FakeAwsApi.Answer(200, "{}"));
        handler(api).handleRequest(Map.of("requestContext",
                Map.of("eventType", "DISCONNECT", "connectionId", "gone=")), null);
        assertEquals(List.of("GetItem"), api.calls.stream().map(FakeAwsApi.Call::target).toList());
    }

    @Test
    void messagesFromTheBrowserAreIgnored() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> new FakeAwsApi.Answer(200, "{}"));
        assertEquals(Map.of("statusCode", 200), handler(api).handleRequest(Map.of("requestContext",
                Map.of("routeKey", "$default", "eventType", "MESSAGE", "connectionId", "abc=")), null));
        assertTrue(api.calls.isEmpty());
    }
}
