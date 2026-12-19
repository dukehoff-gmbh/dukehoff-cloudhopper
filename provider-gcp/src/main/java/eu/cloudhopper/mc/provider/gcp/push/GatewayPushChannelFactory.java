package eu.cloudhopper.mc.provider.gcp.push;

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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushException;
import eu.cloudhopper.mc.runtime.PushTicket;
import eu.cloudhopper.mc.runtime.spi.PushChannelFactory;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Push channels on GCP: Cloud Functions cannot hold WebSocket connections, so a gateway service on
 * Cloud Run does. Tickets point to the gateway; messages go to it by HTTP, each signed with a
 * token for that message.
 *
 * <p>{@code cloudhopper.push.url} is the URL of the gateway ({@code CLOUDHOPPER_PUSH_URL}), and
 * {@code cloudhopper.push.key} the key it shares with the functions ({@code CLOUDHOPPER_PUSH_KEY},
 * from Secret Manager); the generated Terraform sets both.</p>
 */
public class GatewayPushChannelFactory implements PushChannelFactory {

    /** The WebSocket endpoint of the gateway, followed by the channel name. */
    public static final String CONNECT_PATH = "/cloudhopper/push/";
    /** Where the gateway takes messages, followed by the channel name. */
    public static final String MESSAGE_PATH = "/cloudhopper/push-messages/";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /**
     * Connection attempts per message: the first connection of a function instance that has just
     * started can time out. A failed connect has sent nothing, so another attempt sends no duplicate.
     */
    static final int CONNECT_ATTEMPTS = 3;

    private final HttpClient http;
    private final Clock clock;
    private final Duration backoff;
    private volatile Settings settings;

    public GatewayPushChannelFactory() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), Clock.systemUTC(), null,
                Duration.ofMillis(500));
    }

    /**
     * @param backoff the wait before the second connection attempt; it doubles for each further one
     */
    GatewayPushChannelFactory(HttpClient http, Clock clock, Settings settings, Duration backoff) {
        this.http = http;
        this.clock = clock;
        this.settings = settings;
        this.backoff = backoff;
    }

    /**
     * The gateway and the key.
     *
     * @param url the gateway, e.g. {@code https://push-123.europe-west1.run.app}
     * @param key the shared key
     */
    record Settings(String url, byte[] key) {
    }

    @Override
    public <T> PushChannel<T> channel(String name) {
        return new PushChannel<>() {
            @Override
            public PushTicket ticket(String subject, Collection<String> topics) {
                Settings s = settings();
                long expiresAt = clock.instant().plus(PushTokens.TICKET_LIFETIME).getEpochSecond();
                String token = PushTokens.issue(s.key(), name, subject, topics, expiresAt);
                String base = s.url().replaceFirst("^https://", "wss://").replaceFirst("^http://", "ws://");
                return new PushTicket(base + CONNECT_PATH + name + "?token=" + token, expiresAt);
            }

            @Override
            public void send(String topic, long version, T data) {
                PushChannel.checkTopic(topic);
                Settings s = settings();
                byte[] message = envelope(name, topic, version, data);
                long expiresAt = clock.instant().plus(PushTokens.TICKET_LIFETIME).getEpochSecond();
                HttpRequest request = HttpRequest.newBuilder(URI.create(s.url() + MESSAGE_PATH + name))
                        .timeout(TIMEOUT)
                        .header("Authorization", "Bearer " + PushTokens.issueMessage(s.key(), name, topic, message, expiresAt))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(message))
                        .build();
                HttpResponse<String> response;
                try {
                    response = post(request);
                } catch (IOException e) {
                    throw new PushException("Cannot reach the push gateway for channel " + name + ": " + e.getMessage(), e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new PushException("Interrupted while sending to channel " + name, e);
                }
                if (response.statusCode() >= 300) {
                    throw new PushException("The push gateway refused the message to topic " + topic + " of channel "
                            + name + ": " + response.statusCode() + " " + response.body());
                }
            }
        };
    }

    /**
     * Sends the request, again while the connection to the gateway cannot be established; any
     * other failure may have reached the gateway and is not repeated.
     */
    private HttpResponse<String> post(HttpRequest request) throws IOException, InterruptedException {
        Duration wait = backoff;
        for (int attempt = 1; ; attempt++) {
            try {
                return http.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (HttpConnectTimeoutException | ConnectException e) {
                if (attempt >= CONNECT_ATTEMPTS) {
                    throw e;
                }
            }
            Thread.sleep(wait);
            wait = wait.multipliedBy(2);
        }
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

    private Settings settings() {
        Settings s = settings;
        if (s == null) {
            Optional<String> url = ConfigProvider.getConfig().getOptionalValue("cloudhopper.push.url", String.class);
            Optional<String> key = ConfigProvider.getConfig().getOptionalValue("cloudhopper.push.key", String.class);
            if (url.isEmpty() || key.isEmpty()) {
                throw new PushException("Push needs the gateway: CLOUDHOPPER_PUSH_URL and CLOUDHOPPER_PUSH_KEY are not"
                        + " set. The Terraform that gcp-terraform generates sets them for functions with @Push.");
            }
            s = new Settings(url.get().replaceAll("/+$", ""), PushTokens.key(key.get()));
            settings = s;
        }
        return s;
    }
}
