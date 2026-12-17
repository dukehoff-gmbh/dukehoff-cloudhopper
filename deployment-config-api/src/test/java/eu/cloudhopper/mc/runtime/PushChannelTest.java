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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class PushChannelTest {

    @Test
    void acceptsTopicsWithLettersDigitsAndSeparators() {
        for (String topic : List.of("g", "game-42", "game_42", "tenant:acme.game-42", "A".repeat(128))) {
            assertEquals(topic, PushChannel.checkTopic(topic));
        }
    }

    @Test
    void rejectsOtherTopics() {
        for (String topic : java.util.Arrays.asList(null, "", "a b", "a/b", "spiel-ä", "a?token=x",
                "A".repeat(129))) {
            assertThrows(IllegalArgumentException.class, () -> PushChannel.checkTopic(topic), topic);
        }
    }

    @Test
    void channelsWithoutARuntimeModuleFailWhenUsed() {
        PushChannel<String> channel = PushChannels.channel("games");
        PushException e = assertThrows(PushException.class, () -> channel.ticket("user", "game-1"));
        assertEquals("No push implementation for channel games on this target: add the runtime module of the"
                + " target, or check the build warnings", e.getMessage());
        assertThrows(PushException.class, () -> channel.send("game-1", 1, "x"));
    }

    @Test
    void ticketsDoNotShowTheirUrl() {
        assertEquals("PushTicket[expiresAt=42]", new PushTicket("wss://push?token=secret", 42).toString());
    }
}
