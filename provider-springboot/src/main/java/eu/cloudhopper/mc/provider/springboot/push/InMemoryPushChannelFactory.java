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

import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.PushTicket;
import eu.cloudhopper.mc.runtime.spi.PushChannelFactory;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Collection;
import java.util.Locale;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Push channels of this instance: tickets for the WebSocket endpoint of this application
 * ({@link PushWebSocketHandler}), messages to the connections in the {@link PushHub}.
 *
 * <p>The ticket URL starts with {@code cloudhopper.push.url} if it is set (e.g.
 * {@code wss://app.example.com}), else with the scheme and host of the HTTP request that asks for
 * the ticket, as a proxy reports them in {@code X-Forwarded-Proto} and {@code X-Forwarded-Host}.</p>
 */
public class InMemoryPushChannelFactory implements PushChannelFactory {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final PushHub hub;
    private final byte[] key;
    private final String baseUrl;
    private final Clock clock;

    /**
     * @param hub     the connections
     * @param key     the key of the tickets
     * @param baseUrl the URL the endpoint is reached at, e.g. {@code wss://app.example.com}; {@code null}
     *                to take it from the request
     * @param clock   the clock for the expiry of tickets
     */
    public InMemoryPushChannelFactory(PushHub hub, byte[] key, String baseUrl, Clock clock) {
        this.hub = hub;
        this.key = key.clone();
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.replaceAll("/+$", "");
        this.clock = clock;
    }

    @Override
    public <T> PushChannel<T> channel(String name) {
        return new PushChannel<>() {
            @Override
            public PushTicket ticket(String subject, Collection<String> topics) {
                long expiresAt = clock.instant().plus(PushTokens.TICKET_LIFETIME).getEpochSecond();
                String token = PushTokens.issue(key, name, subject, topics, expiresAt);
                return new PushTicket(base(name) + PushWebSocketHandler.PATH + name + "?token=" + token, expiresAt);
            }

            @Override
            public void send(String topic, long version, T data) {
                PushChannel.checkTopic(topic);
                hub.send(name, topic, envelope(name, topic, version, data));
            }
        };
    }

    static String envelope(String channel, String topic, long version, Object data) {
        try {
            ObjectNode envelope = MAPPER.createObjectNode();
            envelope.put("topic", topic);
            envelope.put("version", version);
            envelope.set("data", MAPPER.valueToTree(data));
            return MAPPER.writeValueAsString(envelope);
        } catch (JacksonException e) {
            throw new PushException("Cannot serialize the message for topic " + topic + " of channel " + channel, e);
        }
    }

    private String base(String channel) {
        if (baseUrl != null) {
            return baseUrl;
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            throw new PushException("A ticket for channel " + channel + " outside an HTTP request needs the URL"
                    + " of the application: set cloudhopper.push.url, e.g. wss://app.example.com");
        }
        HttpServletRequest request = servlet.getRequest();
        String proto = first(request.getHeader("X-Forwarded-Proto"), request.getScheme()).toLowerCase(Locale.ROOT);
        String host = first(request.getHeader("X-Forwarded-Host"), request.getHeader("Host"));
        if (host == null) {
            host = request.getServerName() + ":" + request.getServerPort();
        }
        return ("https".equals(proto) || "wss".equals(proto) ? "wss://" : "ws://") + host;
    }

    private static String first(String header, String fallback) {
        if (header == null || header.isBlank()) {
            return fallback;
        }
        int comma = header.indexOf(',');
        return (comma < 0 ? header : header.substring(0, comma)).trim();
    }
}
