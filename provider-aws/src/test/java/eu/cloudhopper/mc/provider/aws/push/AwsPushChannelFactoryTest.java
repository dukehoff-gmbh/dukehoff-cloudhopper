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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.PushTicket;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class AwsPushChannelFactoryTest {

    private static final byte[] KEY = new byte[32];
    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AwsPushChannelFactory.Settings SETTINGS = new AwsPushChannelFactory.Settings(
            "wss://abc.execute-api.eu-central-1.amazonaws.com/push",
            "https://abc.execute-api.eu-central-1.amazonaws.com/push", "shop-push", KEY);

    private static String page(String start, String... connections) {
        String items = java.util.Arrays.stream(connections).map(c -> {
            String[] idAndAt = c.split(" ");
            return "{\"sk\": {\"S\": \"" + idAndAt[0] + "\"}, \"at\": {\"N\": \"" + idAndAt[1] + "\"}}";
        }).collect(Collectors.joining(", "));
        return "{\"Items\": [" + items + "]" + (start == null ? "" : ", \"LastEvaluatedKey\": {\"pk\": {\"S\": \"x\"},"
                + " \"sk\": {\"S\": \"" + start + "\"}}") + "}";
    }

    @Test
    void aTicketPointsToTheStageWithChannelAndToken() {
        PushChannel<String> channel = new AwsPushChannelFactory(new FakeAwsApi(CLOCK, c -> null), CLOCK, SETTINGS)
                .channel("games");
        PushTicket ticket = channel.ticket("alice", List.of("game-1"));
        URI url = URI.create(ticket.getUrl());
        assertEquals("wss", url.getScheme());
        assertEquals("/push", url.getPath());
        String token = url.getQuery().replaceFirst("^channel=games&token=", "");
        PushTokens.Grant grant = PushTokens.verify(KEY, token, "games", NOW);
        assertEquals("alice", grant.subject());
        assertEquals(List.of("game-1"), grant.topics());
    }

    @Test
    void sendPostsTheEnvelopeToEveryConnectionOfTheTopic() {
        long old = NOW.getEpochSecond() - 3600;
        long fresh = NOW.getEpochSecond() - 5;
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> {
            if (call.service().equals("execute-api")) {
                String id = call.uri().getRawPath().substring(call.uri().getRawPath().lastIndexOf('/') + 1);
                return new FakeAwsApi.Answer(id.startsWith("gone") ? 410 : 200, "");
            }
            if (call.target().equals("Query")) {
                return new FakeAwsApi.Answer(200, call.json().has("ExclusiveStartKey")
                        ? page(null, "goneOld= " + old, "goneNew= " + fresh)
                        : page("b=", "a= " + old, "b= " + old));
            }
            return new FakeAwsApi.Answer(200, "{}");
        });
        PushChannel<Map<String, Object>> channel = new AwsPushChannelFactory(api, CLOCK, SETTINGS).channel("games");

        channel.send("game-1", 7, Map.of("score", 3));

        FakeAwsApi.Call query = api.calls("dynamodb").get(0);
        assertEquals("t#games/game-1", query.json().path("ExpressionAttributeValues").path(":pk").path("S").asText());
        Set<String> posted = api.calls("execute-api").stream().map(c -> c.uri().getRawPath()).collect(Collectors.toSet());
        assertEquals(Set.of("/push/@connections/a%3D", "/push/@connections/b%3D", "/push/@connections/goneOld%3D",
                "/push/@connections/goneNew%3D"), posted);
        assertEquals("{\"topic\":\"game-1\",\"version\":7,\"data\":{\"score\":3}}",
                api.calls("execute-api").get(0).body());
        // only the connection that is gone for longer than a $connect can take is removed
        List<FakeAwsApi.Call> deletes = api.calls("dynamodb").stream().filter(c -> c.target().equals("DeleteItem")).toList();
        assertEquals(1, deletes.size());
        assertEquals("goneOld=", deletes.get(0).json().path("Key").path("sk").path("S").asText());
    }

    @Test
    void aMissingPermissionFailsTheSend() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> call.service().equals("execute-api")
                ? new FakeAwsApi.Answer(403, "{\"message\":\"Forbidden\"}")
                : new FakeAwsApi.Answer(200, page(null, "a= 1")));
        PushChannel<String> channel = new AwsPushChannelFactory(api, CLOCK, SETTINGS).channel("games");
        PushException e = assertThrows(PushException.class, () -> channel.send("game-1", 1, "x"));
        assertTrue(e.getMessage().contains("execute-api:ManageConnections"), e.getMessage());
    }

    @Test
    void aMessageLargerThanApiGatewayAllowsIsRefusedBeforeSending() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> new FakeAwsApi.Answer(200, "{}"));
        PushChannel<String> channel = new AwsPushChannelFactory(api, CLOCK, SETTINGS).channel("games");
        PushException e = assertThrows(PushException.class,
                () -> channel.send("game-1", 1, "x".repeat(AwsPushChannelFactory.MAX_MESSAGE_BYTES)));
        assertTrue(e.getMessage().contains("at most"), e.getMessage());
        assertTrue(api.calls.isEmpty());
    }

    @Test
    void noConnectionsNoPosts() {
        FakeAwsApi api = new FakeAwsApi(CLOCK, call -> new FakeAwsApi.Answer(200, "{\"Items\": []}"));
        new AwsPushChannelFactory(api, CLOCK, SETTINGS).<String>channel("games").send("game-1", 1, "x");
        assertEquals(1, api.calls.size());
    }
}
