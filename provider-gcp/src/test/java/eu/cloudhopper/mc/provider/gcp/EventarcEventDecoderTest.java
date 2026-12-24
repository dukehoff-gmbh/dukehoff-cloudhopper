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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.cloudhopper.mc.runtime.spi.EventDeliveryDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventarcEventDecoderTest {

    private final EventarcEventDecoder decoder = new EventarcEventDecoder("dev-");

    @Test
    void readsAPubSubMessage() {
        String data = Base64.getEncoder().encodeToString("{\"item\":\"book\",\"quantity\":3}".getBytes(StandardCharsets.UTF_8));
        String envelope = "{\"message\":{\"data\":\"" + data + "\",\"attributes\":{\"origin\":\"shop\"},"
                + "\"messageId\":\"m-1\",\"publishTime\":\"2026-12-24T08:00:00Z\"},\"subscription\":\"s\",\"deliveryAttempt\":2}";

        EventDeliveryDecoder.Event event = decoder.decode(envelope, Map.of("ce-type", EventarcEventDecoder.PUBSUB_MESSAGE_PUBLISHED,
                "ce-id", "c-1", "ce-source", "//pubsub.googleapis.com/projects/p/topics/orders"));

        assertEquals("{\"item\":\"book\",\"quantity\":3}", event.data());
        assertEquals("m-1", event.metadata().getId());
        assertEquals("//pubsub.googleapis.com/projects/p/topics/orders", event.metadata().getSource());
        assertEquals(Instant.parse("2026-12-24T08:00:00Z"), event.metadata().getTime());
        assertEquals(2, event.metadata().getDeliveryAttempt());
        assertEquals(Map.of("origin", "shop"), event.metadata().getAttributes());
    }

    @Test
    void aMessageWithoutDataHasNone() {
        EventDeliveryDecoder.Event event = decoder.decode("{\"message\":{\"messageId\":\"m-2\"}}",
                Map.of("ce-type", EventarcEventDecoder.PUBSUB_MESSAGE_PUBLISHED));

        assertNull(event.data());
        assertEquals(0, event.metadata().getDeliveryAttempt());
    }

    @Test
    void readsAStorageObjectWithoutTheNamePrefix() {
        EventDeliveryDecoder.Event event = decoder.decode(
                "{\"bucket\":\"dev-uploads\",\"name\":\"a/b.txt\",\"size\":\"42\",\"contentType\":\"text/plain\"}",
                Map.of("ce-type", EventarcEventDecoder.STORAGE_OBJECT_FINALIZED, "ce-id", "e-1", "ce-time", "2026-12-24T08:00:00Z"));

        assertEquals("{\"bucket\":\"uploads\",\"key\":\"a/b.txt\",\"size\":42}", event.data());
        assertEquals("e-1", event.metadata().getId());
        assertEquals(Instant.parse("2026-12-24T08:00:00Z"), event.metadata().getTime());
        assertEquals(Map.of("contentType", "text/plain"), event.metadata().getAttributes());
    }

    @Test
    void otherDeliveriesAreNotItsOwn() {
        assertNull(decoder.decode("{}", Map.of("ce-type", "com.example.other")));
        assertNull(decoder.decode("{}", Map.of()));
    }

    @Test
    void aDeliveryThatIsNotJsonIsAnError() {
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decode("not json", Map.of("ce-type", EventarcEventDecoder.STORAGE_OBJECT_FINALIZED)));
    }
}
