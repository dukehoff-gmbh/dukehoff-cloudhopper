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

import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import eu.cloudhopper.mc.runtime.PushEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import tools.jackson.databind.ObjectMapper;

/**
 * Calls the {@code @EventTrigger(source = PUSH)} functions of a channel when a browser connects or
 * disconnects, in the background, once: a failed call is logged, not repeated.
 */
public class PushEvents {

    private static final Logger LOG = Logger.getLogger(PushEvents.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Supplier<List<EventEndpoint>> endpoints;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * @param endpoints the event functions of the application, asked on each event: the
     *                  endpoints are beans that may be created after this one
     */
    public PushEvents(Supplier<List<EventEndpoint>> endpoints) {
        this.endpoints = endpoints;
    }

    /**
     * Reports a connect or disconnect to the functions of the event's channel.
     *
     * @param event the event
     */
    public void report(PushEvent event) {
        List<EventEndpoint> listeners = endpoints.get().stream()
                .filter(e -> e.source() == EventSource.PUSH && e.name().equals(event.getChannel())).toList();
        if (listeners.isEmpty()) {
            return;
        }
        String body = MAPPER.writeValueAsString(event);
        Map<String, String> headers = Map.of("ce-id", UUID.randomUUID().toString(), "ce-source", event.getChannel(),
                "ce-time", Instant.now().toString());
        for (EventEndpoint listener : listeners) {
            executor.execute(() -> {
                try {
                    listener.deliver(body, headers, 1);
                } catch (Exception e) {
                    LOG.log(Level.WARNING, "Function " + listener.functionId() + " failed on " + event, e);
                }
            });
        }
    }
}
