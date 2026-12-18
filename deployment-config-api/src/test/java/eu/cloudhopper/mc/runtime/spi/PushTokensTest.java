package eu.cloudhopper.mc.runtime.spi;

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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class PushTokensTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final Instant NOW = Instant.ofEpochSecond(1_000_000);

    @Test
    void grantsWhatTheTokenNames() {
        String token = PushTokens.issue(KEY, "games", "user.1@example.com", List.of("game-1", "lobby"), 1_000_120);
        assertEquals(new PushTokens.Grant("games", "user.1@example.com", List.of("game-1", "lobby"), 1_000_120),
                PushTokens.verify(KEY, token, "games", NOW));
        assertNull(PushTokens.verify(KEY, PushTokens.issue(KEY, "games", null, List.of("g"), 1_000_120),
                "games", NOW).subject());
    }

    @Test
    void refusesChangedForeignExpiredAndMalformedTokens() {
        String token = PushTokens.issue(KEY, "games", "alice", List.of("game-1"), 1_000_120);
        String[] parts = token.split("\\.");
        String otherTopic = String.join(".", parts[0], parts[1], parts[2], parts[3],
                Base64.getUrlEncoder().withoutPadding().encodeToString("game-2".getBytes(StandardCharsets.UTF_8)),
                parts[5]);
        byte[] otherKey = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.US_ASCII);

        assertEquals("invalid signature", refused(otherTopic, "games", NOW));
        // every other last character, including those that decode to the same bytes
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        String head = token.substring(0, token.length() - 1);
        for (char c : alphabet.toCharArray()) {
            if (c != token.charAt(token.length() - 1)) {
                assertEquals("invalid signature", refused(head + c, "games", NOW), "last character " + c);
            }
        }
        assertEquals("invalid signature", refused(head + "~", "games", NOW));
        assertEquals("invalid signature", assertThrows(IllegalArgumentException.class,
                () -> PushTokens.verify(otherKey, token, "games", NOW)).getMessage());
        assertEquals("token for channel games, not chat", refused(token, "chat", NOW));
        assertEquals("token expired", refused(token, "games", Instant.ofEpochSecond(1_000_120)));
        for (String malformed : java.util.Arrays.asList(null, "", "v1.a.b", "v2.a.b.c.d.e", token + ".x")) {
            assertEquals("not a push token", refused(malformed, "games", NOW));
        }
    }

    @Test
    void messageTokensAreBoundToTheMessageAndNotUsableAsTickets() {
        byte[] message = "{\"topic\":\"game-1\",\"version\":1,\"data\":{}}".getBytes(StandardCharsets.UTF_8);
        String token = PushTokens.issueMessage(KEY, "games", "game-1", message, 1_000_120);

        assertEquals("game-1", PushTokens.verifyMessage(KEY, token, "games", message, NOW));
        assertEquals("token for another message", assertThrows(IllegalArgumentException.class,
                () -> PushTokens.verifyMessage(KEY, token, "games", "{}".getBytes(StandardCharsets.UTF_8), NOW))
                .getMessage());
        assertEquals("invalid signature", refused(token, "games", NOW));
        String ticket = PushTokens.issue(KEY, "games", "alice", List.of("game-1"), 1_000_120);
        assertEquals("invalid signature", assertThrows(IllegalArgumentException.class,
                () -> PushTokens.verifyMessage(KEY, ticket, "games", message, NOW)).getMessage());
    }

    @Test
    void checksTopicsAndKeys() {
        assertThrows(IllegalArgumentException.class, () -> PushTokens.issue(KEY, "games", "a", List.of(), 1));
        assertThrows(IllegalArgumentException.class, () -> PushTokens.issue(KEY, "games", "a", List.of("a,b"), 1));
        assertThrows(IllegalArgumentException.class, () -> PushTokens.issue(new byte[16], "games", "a", List.of("a"), 1));
        assertEquals(32, PushTokens.key(Base64.getEncoder().encodeToString(KEY)).length);
        assertEquals(32, PushTokens.key(Base64.getUrlEncoder().withoutPadding().encodeToString(KEY)).length);
        assertEquals("The push key has 16 bytes; it needs at least 32", assertThrows(IllegalArgumentException.class,
                () -> PushTokens.key(Base64.getEncoder().encodeToString(new byte[16]))).getMessage());
    }

    private static String refused(String token, String channel, Instant now) {
        return assertThrows(IllegalArgumentException.class, () -> PushTokens.verify(KEY, token, channel, now))
                .getMessage();
    }
}
