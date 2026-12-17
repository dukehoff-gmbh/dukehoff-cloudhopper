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

import eu.cloudhopper.mc.runtime.PushEvent;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.time.Clock;
import java.util.Map;
import java.util.logging.Logger;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The WebSocket endpoint of the push channels, {@value #PATH}{@code <channel>?token=...}: checks
 * the token of the ticket in the handshake, adds the connection to the {@link PushHub} and reports
 * connect and disconnect. Messages from the browser are ignored: browsers write through HTTP
 * functions.
 */
public class PushWebSocketHandler extends TextWebSocketHandler implements HandshakeInterceptor {

    /** The path of the endpoint, followed by the channel name. */
    public static final String PATH = "/cloudhopper/push/";

    private static final Logger LOG = Logger.getLogger(PushWebSocketHandler.class.getName());
    private static final String GRANT = PushWebSocketHandler.class.getName() + ".grant";
    private static final String CONNECTION = PushWebSocketHandler.class.getName() + ".connection";

    private final PushHub hub;
    private final PushEvents events;
    private final byte[] key;
    private final Clock clock;

    public PushWebSocketHandler(PushHub hub, PushEvents events, byte[] key, Clock clock) {
        this.hub = hub;
        this.events = events;
        this.key = key.clone();
        this.clock = clock;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String path = request.getURI().getPath();
        String channel = path.substring(path.lastIndexOf('/') + 1);
        String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
        try {
            attributes.put(GRANT, PushTokens.verify(key, token, channel, clock.instant()));
            return true;
        } catch (IllegalArgumentException e) {
            // without the token: the URL is a credential
            LOG.info("Refused push connection to " + channel + ": " + e.getMessage());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
            Exception exception) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        PushTokens.Grant grant = (PushTokens.Grant) session.getAttributes().get(GRANT);
        PushHub.Connection connection = hub.add(grant.channel(), grant.subject(), grant.topics(), session);
        session.getAttributes().put(CONNECTION, connection);
        events.report(event(PushEvent.Type.CONNECTED, connection));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // server to browser only
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        session.close(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        PushHub.Connection connection = (PushHub.Connection) session.getAttributes().get(CONNECTION);
        if (connection != null && hub.remove(connection)) {
            events.report(event(PushEvent.Type.DISCONNECTED, connection));
        }
    }

    private static PushEvent event(PushEvent.Type type, PushHub.Connection connection) {
        return new PushEvent(type, connection.channel(), connection.id(), connection.subject(), connection.topics());
    }
}
