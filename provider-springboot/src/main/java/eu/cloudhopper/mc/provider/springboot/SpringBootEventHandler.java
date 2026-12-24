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

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;
import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.provider.http.LocalHandlerContext;
import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import eu.cloudhopper.mc.runtime.EventHandlerContext;
import eu.cloudhopper.mc.runtime.EventMetadata;
import eu.cloudhopper.mc.runtime.Headers;
import eu.cloudhopper.mc.runtime.StorageEvent;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Base class for exposing an event-triggered Cloudhopper function as a Spring Boot endpoint,
 * {@code POST /events/<function name>}.
 * <p>
 * The request follows the CloudEvents HTTP binding in binary mode: the body is the event data
 * (for a queue, the message as JSON; for a bucket, {@code {"bucket": ..., "key": ..., "size": ...}},
 * where {@code bucket} defaults to the name in the annotation), and the optional headers {@code ce-id}, {@code ce-source}
 * and {@code ce-time} fill the {@link EventMetadata}; other {@code ce-*} headers become its
 * attributes. Events Eventarc delivers (Cloud Run) are recognized by their {@code ce-type}: a
 * Pub/Sub message ({@value #PUBSUB_MESSAGE_PUBLISHED}) arrives in its push envelope, whose data
 * is the message; a Cloud Storage object ({@value #STORAGE_OBJECT_FINALIZED}) as the object
 * resource with {@code bucket}, {@code name} and {@code size}. A successful invocation answers {@code 204 No Content}; an exception answers with
 * an error status, so that the caller can deliver the event again.
 *
 * @param <I> input type
 * @param <O> output type (ignored for events)
 */
public abstract class SpringBootEventHandler<I, O> implements EventEndpoint {

    private static final Set<String> CORE_ATTRIBUTES = Set.of("ce-id", "ce-source", "ce-time", "ce-type", "ce-specversion");

    /** The CloudEvent type Eventarc sets for Pub/Sub messages. */
    static final String PUBSUB_MESSAGE_PUBLISHED = "google.cloud.pubsub.topic.v1.messagePublished";

    /** The CloudEvent type Eventarc sets for objects created or overwritten in Cloud Storage. */
    static final String STORAGE_OBJECT_FINALIZED = "google.cloud.storage.object.v1.finalized";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CloudRequestHandler<I, O> handler;
    private final JavaType inputType;
    private final String functionId;
    private final EventSource source;
    private final String name;

    /**
     * @param handler    the function
     * @param inputType  the type of the event data
     * @param functionId the function id
     * @param source     where the events come from
     * @param name       the name of the queue or bucket
     */
    protected SpringBootEventHandler(CloudRequestHandler<I, O> handler, TypeReference<I> inputType,
                                     String functionId, EventSource source, String name) {
        this.handler = Objects.requireNonNull(handler);
        this.inputType = objectMapper.getTypeFactory().constructType(inputType);
        this.functionId = functionId;
        this.source = source;
        this.name = name;
    }

    /**
     * Creates a handler that only serves its HTTP endpoint; broker bindings do not see it,
     * because it does not know its queue.
     *
     * @param handler   the function
     * @param inputType the type of the event data
     * @deprecated generated code passes function id, source and name
     */
    @Deprecated
    protected SpringBootEventHandler(CloudRequestHandler<I, O> handler, TypeReference<I> inputType) {
        this(handler, inputType, null, null, null);
    }

    @Override
    public String functionId() {
        return functionId;
    }

    @Override
    public EventSource source() {
        return source;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public void deliver(String body, Map<String, String> headers, int deliveryAttempt) throws IOException {
        invoke(body, headers, name, deliveryAttempt);
    }

    /**
     * Invokes the function for one event.
     *
     * @param body          the event data, or {@code null}
     * @param headers       the request headers (first value of each)
     * @param defaultSource the source reported when the request has no {@code ce-source} header
     * @return {@code 204 No Content}
     * @throws IOException if the body is not valid JSON for the input type
     */
    public ResponseEntity<Void> handleEvent(String body, Map<String, String> headers, String defaultSource)
            throws IOException {
        invoke(body, headers, defaultSource, 0);
        return ResponseEntity.noContent().build();
    }

    private void invoke(String body, Map<String, String> headers, String defaultSource, int deliveryAttempt)
            throws IOException {
        Map<String, String> h = Headers.of(headers);
        Map<String, String> attributes = new HashMap<>();
        h.forEach((name, value) -> {
            String key = name.toLowerCase(Locale.ROOT);
            if (key.startsWith("ce-") && !CORE_ATTRIBUTES.contains(key)) {
                attributes.put(key.substring(3), value);
            }
        });
        String id = h.get("ce-id");
        String time = h.get("ce-time");
        int attempt = deliveryAttempt;
        I input;
        String type = h.get("ce-type");
        if (PUBSUB_MESSAGE_PUBLISHED.equals(type)) {
            // Eventarc delivers a Pub/Sub message in the push envelope
            JsonNode envelope = tree(body);
            JsonNode message = envelope.path("message");
            String data = message.hasNonNull("data")
                    ? new String(Base64.getDecoder().decode(message.get("data").asText()), StandardCharsets.UTF_8)
                    : null;
            message.path("attributes").properties().forEach(e -> attributes.put(e.getKey(), e.getValue().asText()));
            id = message.hasNonNull("messageId") ? message.get("messageId").asText() : id;
            time = message.hasNonNull("publishTime") ? message.get("publishTime").asText() : time;
            // only set when the subscription has a dead-letter policy
            attempt = envelope.hasNonNull("deliveryAttempt") ? envelope.get("deliveryAttempt").asInt() : attempt;
            input = parseBody(data, defaultSource);
        } else if (STORAGE_OBJECT_FINALIZED.equals(type)) {
            // Eventarc delivers the Cloud Storage object resource
            JsonNode object = tree(body);
            if (object.hasNonNull("contentType")) {
                attributes.put("contentType", object.get("contentType").asText());
            }
            input = storageEvent(object.path("bucket").asText(defaultSource), object.path("name").asText(null),
                    object.path("size").asLong(-1));
        } else {
            input = parseBody(body, defaultSource);
        }
        EventMetadata meta = new EventMetadata(
                id != null ? id : UUID.randomUUID().toString(),
                h.getOrDefault("ce-source", defaultSource),
                parseTime(time),
                attempt,
                attributes);
        try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(functionId)) {
            handler.handleRequest(input, new EventHandlerContext(new LocalHandlerContext(UUID.randomUUID().toString(), functionId), meta));
        }
    }

    private JsonNode tree(String body) throws IOException {
        try {
            return body == null || body.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(body);
        } catch (JacksonException e) {
            throw new IOException(e.getOriginalMessage(), e);
        }
    }

    /**
     * A storage event for the input type, or {@code null} for another type. The bucket is the
     * name in the annotation: without the name prefix of the deployment
     * ({@code CLOUDHOPPER_NAME_PREFIX}), which a platform's event carries.
     */
    @SuppressWarnings("unchecked")
    private I storageEvent(String bucket, String key, long size) {
        if (inputType.getRawClass() != StorageEvent.class) {
            return null;
        }
        if (key == null) {
            throw new IllegalArgumentException("A storage event needs the name of the object");
        }
        return (I) new StorageEvent(withoutNamePrefix(bucket, System.getenv("CLOUDHOPPER_NAME_PREFIX")), key, size,
                StorageEvent.Kind.CREATED);
    }

    static String withoutNamePrefix(String name, String prefix) {
        return name != null && prefix != null && !prefix.isEmpty() && name.startsWith(prefix)
                ? name.substring(prefix.length())
                : name;
    }

    private static Instant parseTime(String time) {
        if (time == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(time).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private I parseBody(String body, String defaultSource) throws IOException {
        try {
            return parseJson(body, defaultSource);
        } catch (JacksonException e) {
            // Jackson 3 exceptions are unchecked; callers expect an IOException for invalid JSON
            throw new IOException(e.getOriginalMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private I parseJson(String body, String defaultSource) {
        if (body == null || body.isEmpty() || inputType.getRawClass() == Void.class) {
            return null;
        }
        if (inputType.getRawClass() == String.class) {
            return (I) body;
        }
        if (inputType.getRawClass() == StorageEvent.class) {
            JsonNode node = objectMapper.readTree(body);
            if (!node.hasNonNull("key")) {
                throw new IllegalArgumentException("A storage event needs a \"key\"");
            }
            return (I) new StorageEvent(node.path("bucket").asText(defaultSource), node.path("key").asText(),
                    node.path("size").asLong(-1), StorageEvent.Kind.CREATED);
        }
        return objectMapper.readValue(body, inputType);
    }
}
