package eu.cloudhopper.mc.provider.springboot;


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

import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import eu.cloudhopper.mc.runtime.EventHandlerContext;
import eu.cloudhopper.mc.runtime.HandlerContext;
import eu.cloudhopper.mc.runtime.StorageEvent;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;

/** Queue messages with properties the input type does not have (Jackson 3 ignores them by default). */
class SpringBootEventHandlerTest {

    public record Order(String item, int quantity) {
    }

    @Test
    void ignoresPropertiesTheInputTypeDoesNotHave() throws Exception {
        List<Order> received = new ArrayList<>();
        CloudRequestHandler<Order, Void> handler = new CloudRequestHandler<>() {
            @Override
            public Void handleRequest(Order order, Map<String, String> path, Map<String, String> query,
                                      HandlerContext ctx) {
                received.add(order);
                return null;
            }
        };
        SpringBootEventHandler<Order, Void> events = new SpringBootEventHandler<>(handler,
                new TypeReference<Order>() { }, "orders", EventSource.QUEUE, "orders") {
        };

        events.deliver("{\"item\":\"book\",\"quantity\":2,\"gift\":true,\"note\":{\"text\":\"x\"}}", Map.of(), 0);

        assertEquals(List.of(new Order("book", 2)), received);
    }

    @Test
    void readsAPubSubMessageEventarcDelivers() throws Exception {
        List<Order> received = new ArrayList<>();
        List<HandlerContext> contexts = new ArrayList<>();
        CloudRequestHandler<Order, Void> handler = new CloudRequestHandler<>() {
            @Override
            public Void handleRequest(Order order, Map<String, String> path, Map<String, String> query,
                                      HandlerContext ctx) {
                received.add(order);
                contexts.add(ctx);
                return null;
            }
        };
        SpringBootEventHandler<Order, Void> events = new SpringBootEventHandler<>(handler,
                new TypeReference<Order>() { }, "orders", EventSource.QUEUE, "orders") {
        };
        String data = Base64.getEncoder().encodeToString("{\"item\":\"book\",\"quantity\":3}".getBytes(StandardCharsets.UTF_8));
        String envelope = "{\"message\":{\"data\":\"" + data + "\",\"attributes\":{\"origin\":\"shop\"},"
                + "\"messageId\":\"m-1\",\"publishTime\":\"2026-12-24T08:00:00Z\"},\"subscription\":\"s\",\"deliveryAttempt\":2}";

        events.handleEvent(envelope, Map.of("ce-type", SpringBootEventHandler.PUBSUB_MESSAGE_PUBLISHED, "ce-id", "c-1",
                "ce-source", "//pubsub.googleapis.com/projects/p/topics/orders"), "orders");

        assertEquals(List.of(new Order("book", 3)), received);
        var meta = ((EventHandlerContext) contexts.get(0)).getEventMetadata();
        assertEquals("m-1", meta.getId());
        assertEquals(2, meta.getDeliveryAttempt());
        assertEquals("shop", meta.getAttributes().get("origin"));
        assertEquals(java.time.Instant.parse("2026-12-24T08:00:00Z"), meta.getTime());
    }

    @Test
    void readsAStorageObjectEventarcDelivers() throws Exception {
        List<StorageEvent> received = new ArrayList<>();
        CloudRequestHandler<StorageEvent, Void> handler = new CloudRequestHandler<>() {
            @Override
            public Void handleRequest(StorageEvent event, Map<String, String> path, Map<String, String> query,
                                      HandlerContext ctx) {
                received.add(event);
                return null;
            }
        };
        SpringBootEventHandler<StorageEvent, Void> events = new SpringBootEventHandler<>(handler,
                new TypeReference<StorageEvent>() { }, "uploads", EventSource.STORAGE, "uploads") {
        };

        events.handleEvent("{\"bucket\":\"uploads\",\"name\":\"a/b.txt\",\"size\":\"42\",\"contentType\":\"text/plain\"}",
                Map.of("ce-type", SpringBootEventHandler.STORAGE_OBJECT_FINALIZED), "uploads");

        assertEquals(List.of(new StorageEvent("uploads", "a/b.txt", 42, StorageEvent.Kind.CREATED)), received);
    }

    @Test
    void theNamePrefixIsRemovedFromTheBucket() {
        assertEquals("uploads", SpringBootEventHandler.withoutNamePrefix("dev-uploads", "dev-"));
        assertEquals("other", SpringBootEventHandler.withoutNamePrefix("other", "dev-"));
        assertEquals("uploads", SpringBootEventHandler.withoutNamePrefix("uploads", null));
    }
}
