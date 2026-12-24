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
    void aDecoderReadsTheDeliveriesOfItsPlatform() throws Exception {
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

        events.handleEvent("data:{\"item\":\"book\",\"quantity\":3}",
                Map.of("Ce-Type", WrappedDeliveryDecoder.TYPE, "X-Id", "m-1"), "orders");

        assertEquals(List.of(new Order("book", 3)), received);
        var meta = ((EventHandlerContext) contexts.get(0)).getEventMetadata();
        assertEquals("m-1", meta.getId());
        assertEquals("orders", meta.getSource());
        assertEquals(3, meta.getDeliveryAttempt());
        assertEquals("yes", meta.getAttributes().get("wrapped"));
    }

    @Test
    void aMalformedDeliveryIsAnError() {
        SpringBootEventHandler<Order, Void> events = new SpringBootEventHandler<>((o, p, q, c) -> null,
                new TypeReference<Order>() { }, "orders", EventSource.QUEUE, "orders") {
        };
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> events.handleEvent("plain", Map.of("ce-type", WrappedDeliveryDecoder.TYPE), "orders"));
    }
}
