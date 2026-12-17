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

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * The WebSocket connections of this instance, by channel and topic, and the delivery of messages
 * to them. Messages reach only the connections of this instance; several instances need a
 * service between them.
 */
public class PushHub implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(PushHub.class.getName());
    /** How long a send to a slow connection may block before it is closed. */
    private static final int SEND_TIME_LIMIT_MILLIS = 10_000;
    /** How much may queue up for a slow connection before it is closed. */
    private static final int BUFFER_SIZE_LIMIT = 1024 * 1024;
    /** Pings keep idle connections open through proxies and load balancers. */
    private static final long PING_SECONDS = 30;

    /**
     * A connection.
     *
     * @param id      unique within this instance
     * @param channel the channel
     * @param subject who connected
     * @param topics  the topics it receives
     * @param session the WebSocket session, safe for concurrent sends
     */
    public record Connection(String id, String channel, String subject, List<String> topics,
            WebSocketSession session) {
    }

    private final Map<String, Map<String, Set<Connection>>> topics = new ConcurrentHashMap<>();
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService pings = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "cloudhopper-push-ping");
        thread.setDaemon(true);
        return thread;
    });

    public PushHub() {
        pings.scheduleAtFixedRate(this::ping, PING_SECONDS, PING_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Adds a connection: it receives every message sent to its topics from now on.
     *
     * @param channel the channel
     * @param subject who connected
     * @param topics  the topics
     * @param session the WebSocket session
     * @return the connection
     */
    public Connection add(String channel, String subject, List<String> topics, WebSocketSession session) {
        Connection connection = new Connection(session.getId(), channel, subject, List.copyOf(topics),
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, BUFFER_SIZE_LIMIT));
        connections.add(connection);
        Map<String, Set<Connection>> byTopic = this.topics.computeIfAbsent(channel, c -> new ConcurrentHashMap<>());
        for (String topic : connection.topics()) {
            byTopic.computeIfAbsent(topic, t -> ConcurrentHashMap.newKeySet()).add(connection);
        }
        return connection;
    }

    /**
     * Removes a connection.
     *
     * @param connection the connection
     * @return whether it was there
     */
    public boolean remove(Connection connection) {
        if (!connections.remove(connection)) {
            return false;
        }
        Map<String, Set<Connection>> byTopic = topics.get(connection.channel());
        if (byTopic != null) {
            for (String topic : connection.topics()) {
                byTopic.computeIfPresent(topic, (t, members) -> {
                    members.remove(connection);
                    return members.isEmpty() ? null : members;
                });
            }
        }
        return true;
    }

    /**
     * Sends a message to the connections of a topic.
     *
     * @param channel the channel
     * @param topic   the topic
     * @param json    the message
     * @return how many connections it was handed to
     */
    public int send(String channel, String topic, String json) {
        Map<String, Set<Connection>> byTopic = topics.get(channel);
        Set<Connection> members = byTopic == null ? null : byTopic.get(topic);
        if (members == null) {
            return 0;
        }
        TextMessage message = new TextMessage(json);
        int sent = 0;
        for (Connection connection : members) {
            try {
                connection.session().sendMessage(message);
                sent++;
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.FINE, "Closing push connection " + connection.id() + " after a failed send", e);
                close(connection, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
        return sent;
    }

    /**
     * The open connections, for tests and metrics.
     *
     * @return the number of connections
     */
    public int size() {
        return connections.size();
    }

    private void ping() {
        PingMessage ping = new PingMessage();
        for (Connection connection : connections) {
            try {
                connection.session().sendMessage(ping);
            } catch (IOException | RuntimeException e) {
                close(connection, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }

    private static void close(Connection connection, CloseStatus status) {
        try {
            connection.session().close(status);
        } catch (IOException | RuntimeException ignored) {
            // the handler removes the connection when the session reports the close
        }
    }

    @Override
    public void close() {
        pings.shutdownNow();
        connections.forEach(connection -> close(connection, CloseStatus.GOING_AWAY));
    }
}
