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

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.cloudhopper.mc.provider.aws.auth.AwsCredentials;
import eu.cloudhopper.mc.runtime.PushEvent;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * The Lambda function behind the routes {@code $connect} and {@code $disconnect} of the WebSocket
 * API that aws-terraform generates for {@code @Push} channels.
 * <ul>
 * <li>{@code $connect} checks the ticket ({@code ?channel=...&token=...}) and answers 401 for an
 * invalid one, so that API Gateway refuses the connection before anything is stored. It then
 * stores the connection and its topics and reports CONNECTED to the PUSH functions of the
 * channel.</li>
 * <li>{@code $disconnect} removes the connection and reports DISCONNECTED. API Gateway calls it
 * on a best effort basis; the items of a connection it misses expire.</li>
 * </ul>
 * The PUSH functions are invoked asynchronously; Lambda retries a failed invocation.
 *
 * <p>Settings: {@code CLOUDHOPPER_PUSH_TABLE}, {@code CLOUDHOPPER_PUSH_FUNCTIONS} (a JSON object
 * from channel to the ARNs of its PUSH functions) and the secret {@code cloudhopper.push.key}.</p>
 */
public class PushConnectionHandler implements RequestHandler<Object, Object> {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int INVOKE_ATTEMPTS = 3;

    private final Clock clock;
    private volatile AwsApi api;
    private volatile Settings settings;

    public PushConnectionHandler() {
        this(null, Clock.systemUTC(), null);
    }

    PushConnectionHandler(AwsApi api, Clock clock, Settings settings) {
        this.api = api;
        this.clock = clock;
        this.settings = settings;
    }

    /**
     * @param table     the connections table
     * @param functions the ARNs of the PUSH functions, by channel
     * @param key       the shared key
     */
    record Settings(String table, Map<String, List<String>> functions, byte[] key) {
    }

    @Override
    public Object handleRequest(Object input, Context context) {
        Map<?, ?> event = input instanceof Map<?, ?> map ? map : Map.of();
        Map<?, ?> request = event.get("requestContext") instanceof Map<?, ?> r ? r : Map.of();
        String connectionId = string(request.get("connectionId"));
        String type = string(request.get("eventType"));
        if (connectionId == null) {
            return status(400);
        }
        if ("CONNECT".equals(type)) {
            Map<?, ?> query = event.get("queryStringParameters") instanceof Map<?, ?> q ? q : Map.of();
            return connect(connectionId, string(query.get("channel")), string(query.get("token")));
        }
        if ("DISCONNECT".equals(type)) {
            return disconnect(connectionId);
        }
        // messages from the browser (keepalive) need no answer
        return status(200);
    }

    private Map<String, Object> connect(String connectionId, String channel, String token) {
        Settings s = settings();
        PushTokens.Grant grant;
        try {
            if (channel == null) {
                throw new IllegalArgumentException("no channel");
            }
            grant = PushTokens.verify(s.key(), token, channel, clock.instant());
        } catch (IllegalArgumentException e) {
            System.err.println("Cloudhopper: push connection refused: " + e.getMessage());
            return status(401);
        }
        PushConnections.Connection connection = new PushConnections.Connection(connectionId, channel, grant.subject(),
                grant.topics(), clock.instant().getEpochSecond());
        connections(s).add(connection);
        report(s, PushEvent.Type.CONNECTED, connection);
        return status(200);
    }

    private Map<String, Object> disconnect(String connectionId) {
        Settings s = settings();
        PushConnections connections = connections(s);
        PushConnections.Connection connection = connections.get(connectionId);
        if (connection != null) {
            connections.remove(connection);
            report(s, PushEvent.Type.DISCONNECTED, connection);
        }
        return status(200);
    }

    /** Invokes the PUSH functions of the channel asynchronously with the event. */
    private void report(Settings s, PushEvent.Type type, PushConnections.Connection connection) {
        List<String> functions = s.functions().getOrDefault(connection.channel(), List.of());
        if (functions.isEmpty()) {
            return;
        }
        byte[] payload = event(type, connection);
        for (String function : functions) {
            invoke(function, payload);
        }
    }

    /** The event as the PUSH function's input ({@link PushEvent}), written without reflection. */
    static byte[] event(PushEvent.Type type, PushConnections.Connection connection) {
        ObjectNode event = MAPPER.createObjectNode();
        event.put("type", type.name());
        event.put("channel", connection.channel());
        event.put("connectionId", connection.id());
        if (connection.subject() != null) {
            event.put("subject", connection.subject());
        }
        ArrayNode topics = event.putArray("topics");
        connection.topics().forEach(topics::add);
        try {
            return MAPPER.writeValueAsBytes(event);
        } catch (IOException e) {
            throw new PushException("Cannot write the push event", e);
        }
    }

    private void invoke(String function, byte[] payload) {
        URI uri = URI.create("https://lambda." + api().region() + ".amazonaws.com"
                + (api().region().startsWith("cn-") ? ".cn" : "") + "/2015-03-31/functions/" + AwsApi.encode(function)
                + "/invocations");
        Map<String, String> headers = Map.of("Content-Type", "application/json", "X-Amz-Invocation-Type", "Event");
        String lastError = null;
        for (int attempt = 1; attempt <= INVOKE_ATTEMPTS; attempt++) {
            try {
                HttpResponse<String> response = api().post(uri, "lambda", headers, payload);
                if (response.statusCode() == 202) {
                    return;
                }
                lastError = response.statusCode() + " " + response.body();
                if (response.statusCode() < 500 && response.statusCode() != 429) {
                    break;
                }
            } catch (IOException e) {
                lastError = e.toString();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                Thread.sleep(100L << attempt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        // the connection stays open; only the event is lost
        System.err.println("Cloudhopper: cannot report the push event to " + function + ": " + lastError);
    }

    private PushConnections connections(Settings s) {
        return new PushConnections(MAPPER, api(), PushConnections.endpoint(api().region()), s.table());
    }

    private static Map<String, Object> status(int status) {
        return Map.of("statusCode", status);
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private AwsApi api() {
        AwsApi a = api;
        if (a == null) {
            String region = System.getenv("AWS_REGION");
            if (region == null || region.isBlank()) {
                throw new PushException("Cannot tell the region of the push connections: set AWS_REGION");
            }
            a = new AwsApi(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), region,
                    AwsCredentials::fromEnvironment, clock);
            api = a;
        }
        return a;
    }

    private Settings settings() {
        Settings s = settings;
        if (s == null) {
            String table = System.getenv("CLOUDHOPPER_PUSH_TABLE");
            String functions = System.getenv("CLOUDHOPPER_PUSH_FUNCTIONS");
            String key = ConfigProvider.getConfig().getOptionalValue("cloudhopper.push.key", String.class).orElse(null);
            if (table == null || key == null) {
                throw new PushException("CLOUDHOPPER_PUSH_TABLE and the secret cloudhopper.push.key are not set");
            }
            Map<String, List<String>> byChannel;
            try {
                byChannel = functions == null || functions.isBlank() ? Map.of()
                        : MAPPER.readValue(functions, new TypeReference<Map<String, List<String>>>() { });
            } catch (IOException e) {
                throw new PushException("CLOUDHOPPER_PUSH_FUNCTIONS is not a JSON object of lists", e);
            }
            s = new Settings(table, byChannel, PushTokens.key(key));
            settings = s;
        }
        return s;
    }
}
