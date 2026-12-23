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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.cloudhopper.mc.provider.aws.auth.AwsCredentials;
import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.PushTicket;
import eu.cloudhopper.mc.runtime.spi.PushChannelFactory;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Push channels on AWS: API Gateway holds the WebSocket connections, {@link PushConnectionHandler}
 * stores them in DynamoDB, and {@code send} posts a message to each connection of a topic through
 * the API Gateway Management API ({@code PostToConnection}).
 *
 * <p>The generated Terraform sets, for functions with {@code @Push}:</p>
 * <ul>
 * <li>{@code cloudhopper.push.url} ({@code CLOUDHOPPER_PUSH_URL}): the WebSocket URL of the stage;</li>
 * <li>{@code cloudhopper.push.endpoint} ({@code CLOUDHOPPER_PUSH_ENDPOINT}): the HTTPS URL of the
 * stage for the Management API;</li>
 * <li>{@code cloudhopper.push.table} ({@code CLOUDHOPPER_PUSH_TABLE}): the connections table;</li>
 * <li>{@code cloudhopper.push.key}: the shared key, from Secrets Manager.</li>
 * </ul>
 */
public class AwsPushChannelFactory implements PushChannelFactory {

    /** API Gateway refuses larger messages. */
    static final int MAX_MESSAGE_BYTES = 128 * 1024;
    /** Connections that get a message at the same time. */
    static final int CONCURRENCY = 32;
    /**
     * A connection answers 410 Gone while its {@code $connect} still runs; its items are removed
     * only when it is older than this.
     */
    static final Duration GONE_AFTER = Duration.ofSeconds(60);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Clock clock;
    private volatile AwsApi api;
    private volatile Settings settings;

    public AwsPushChannelFactory() {
        this(null, Clock.systemUTC(), null);
    }

    AwsPushChannelFactory(AwsApi api, Clock clock, Settings settings) {
        this.api = api;
        this.clock = clock;
        this.settings = settings;
    }

    /**
     * Where the connections are and the key.
     *
     * @param url      the WebSocket URL of the stage, e.g. {@code wss://abc.execute-api.eu-central-1.amazonaws.com/push}
     * @param endpoint the HTTPS URL of the stage
     * @param table    the connections table
     * @param key      the shared key
     */
    record Settings(String url, String endpoint, String table, byte[] key) {
    }

    @Override
    public <T> PushChannel<T> channel(String name) {
        return new PushChannel<>() {
            @Override
            public PushTicket ticket(String subject, Collection<String> topics) {
                Settings s = settings();
                long expiresAt = clock.instant().plus(PushTokens.TICKET_LIFETIME).getEpochSecond();
                String token = PushTokens.issue(s.key(), name, subject, topics, expiresAt);
                return new PushTicket(s.url() + "?channel=" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                        + "&token=" + token, expiresAt);
            }

            @Override
            public void send(String topic, long version, T data) {
                PushChannel.checkTopic(topic);
                Settings s = settings();
                byte[] message = envelope(name, topic, version, data);
                if (message.length > MAX_MESSAGE_BYTES) {
                    throw new PushException("The message to topic " + topic + " of channel " + name + " has "
                            + message.length + " bytes; API Gateway delivers at most " + MAX_MESSAGE_BYTES);
                }
                PushConnections connections = new PushConnections(MAPPER, api(), PushConnections.endpoint(api().region()),
                        s.table());
                List<PushConnections.Listener> listeners = new ArrayList<>();
                connections.ofTopic(name, topic, listeners::add);
                deliver(s, connections, name, topic, message, listeners);
            }
        };
    }

    /** Posts the message to every connection, at most {@link #CONCURRENCY} at a time. */
    private void deliver(Settings s, PushConnections connections, String channel, String topic, byte[] message,
            List<PushConnections.Listener> listeners) {
        if (listeners.isEmpty()) {
            return;
        }
        AtomicInteger denied = new AtomicInteger();
        Semaphore permits = new Semaphore(CONCURRENCY);
        long goneBefore = clock.instant().minus(GONE_AFTER).getEpochSecond();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (PushConnections.Listener listener : listeners) {
                permits.acquireUninterruptibly();
                executor.execute(() -> {
                    try {
                        int status = post(s, listener.connectionId(), message);
                        if (status == 410 && listener.connectedAt() < goneBefore) {
                            connections.removeTopic(channel, topic, listener.connectionId());
                        } else if (status == 403) {
                            denied.incrementAndGet();
                        } else if (status >= 300 && status != 410) {
                            System.err.println("Cloudhopper: push to a connection of topic " + topic + " of channel "
                                    + channel + " failed: " + status);
                        }
                    } catch (IOException | RuntimeException e) {
                        System.err.println("Cloudhopper: push to a connection of topic " + topic + " of channel "
                                + channel + " failed: " + e);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        if (denied.get() > 0) {
            throw new PushException("API Gateway refused " + denied.get() + " message(s) to topic " + topic
                    + " of channel " + channel + " (403): the function's role needs execute-api:ManageConnections");
        }
    }

    private int post(Settings s, String connectionId, byte[] message) throws IOException, InterruptedException {
        URI uri = URI.create(s.endpoint() + "/@connections/" + AwsApi.encode(connectionId));
        HttpResponse<String> response = api().post(uri, "execute-api", Map.of("Content-Type", "application/json"),
                message);
        return response.statusCode();
    }

    static byte[] envelope(String channel, String topic, long version, Object data) {
        try {
            ObjectNode envelope = MAPPER.createObjectNode();
            envelope.put("topic", topic);
            envelope.put("version", version);
            envelope.set("data", MAPPER.valueToTree(data));
            return MAPPER.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new PushException("Cannot serialize the message for topic " + topic + " of channel " + channel, e);
        }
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
            Config config = ConfigProvider.getConfig();
            Optional<String> url = config.getOptionalValue("cloudhopper.push.url", String.class);
            Optional<String> endpoint = config.getOptionalValue("cloudhopper.push.endpoint", String.class);
            Optional<String> table = config.getOptionalValue("cloudhopper.push.table", String.class);
            Optional<String> key = config.getOptionalValue("cloudhopper.push.key", String.class);
            if (url.isEmpty() || endpoint.isEmpty() || table.isEmpty() || key.isEmpty()) {
                throw new PushException("Push needs the WebSocket API: CLOUDHOPPER_PUSH_URL, CLOUDHOPPER_PUSH_ENDPOINT,"
                        + " CLOUDHOPPER_PUSH_TABLE and the secret cloudhopper.push.key are not all set. The Terraform"
                        + " that aws-terraform generates sets them for functions with @Push.");
            }
            s = new Settings(url.get().replaceAll("/+$", ""), endpoint.get().replaceAll("/+$", ""), table.get(),
                    PushTokens.key(key.get()));
            settings = s;
        }
        return s;
    }
}
