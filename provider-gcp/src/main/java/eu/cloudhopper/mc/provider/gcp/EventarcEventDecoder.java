package eu.cloudhopper.mc.provider.gcp;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.cloudhopper.mc.runtime.EventMetadata;
import eu.cloudhopper.mc.runtime.spi.EventDeliveryDecoder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads the events Eventarc delivers, for Cloud Functions ({@link GcpCloudFunctionRequestHandler})
 * and for Cloud Run (through {@link java.util.ServiceLoader}), recognized by their {@code ce-type}:
 * <ul>
 *   <li>a Pub/Sub message ({@value #PUBSUB_MESSAGE_PUBLISHED}) in the push envelope
 *   {@code {"message": {"data": <base64>, "attributes": {...}, "messageId": ...,
 *   "publishTime": ...}, "deliveryAttempt": ...}}: the data is the decoded message, the metadata
 *   its ID, publish time, attributes and delivery attempt;</li>
 *   <li>an object created or overwritten in Cloud Storage ({@value #STORAGE_OBJECT_FINALIZED})
 *   as the object resource {@code {"bucket": ..., "name": ..., "size": "123", "contentType": ...}}:
 *   the data is {@code {"bucket": ..., "key": ..., "size": ...}} with the bucket without the
 *   name prefix of the deployment ({@code CLOUDHOPPER_NAME_PREFIX}), the content type an
 *   attribute.</li>
 * </ul>
 */
public final class EventarcEventDecoder implements EventDeliveryDecoder {

    /** The CloudEvent type Eventarc sets for Pub/Sub messages. */
    public static final String PUBSUB_MESSAGE_PUBLISHED = "google.cloud.pubsub.topic.v1.messagePublished";

    /** The CloudEvent type Eventarc sets for objects created or overwritten in Cloud Storage. */
    public static final String STORAGE_OBJECT_FINALIZED = "google.cloud.storage.object.v1.finalized";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String namePrefix;

    /** The decoder of the deployment: the name prefix from {@code CLOUDHOPPER_NAME_PREFIX}. */
    public EventarcEventDecoder() {
        this(System.getenv("CLOUDHOPPER_NAME_PREFIX"));
    }

    EventarcEventDecoder(String namePrefix) {
        this.namePrefix = namePrefix;
    }

    @Override
    public Event decode(String body, Map<String, String> headers) {
        String type = headers.get("ce-type");
        if (PUBSUB_MESSAGE_PUBLISHED.equals(type)) {
            return pubSubMessage(tree(body), headers);
        }
        if (STORAGE_OBJECT_FINALIZED.equals(type)) {
            return storageObject(tree(body), headers);
        }
        return null;
    }

    private static Event pubSubMessage(JsonNode envelope, Map<String, String> headers) {
        JsonNode message = envelope.path("message");
        String data = message.hasNonNull("data")
                ? new String(Base64.getDecoder().decode(message.get("data").asText()), StandardCharsets.UTF_8)
                : null;
        Map<String, String> attributes = new HashMap<>();
        message.path("attributes").fields().forEachRemaining(e -> attributes.put(e.getKey(), e.getValue().asText()));
        String id = message.hasNonNull("messageId") ? message.get("messageId").asText() : headers.get("ce-id");
        String time = message.hasNonNull("publishTime") ? message.get("publishTime").asText() : headers.get("ce-time");
        // only set when the subscription has a dead-letter policy
        int attempt = envelope.path("deliveryAttempt").asInt(0);
        return new Event(data, new EventMetadata(id, headers.get("ce-source"), time(time), attempt, attributes));
    }

    private Event storageObject(JsonNode object, Map<String, String> headers) {
        ObjectNode data = MAPPER.createObjectNode();
        // the function sees the bucket under its name in @EventTrigger, without the deployment's prefix
        data.put("bucket", withoutNamePrefix(object.path("bucket").asText(null), namePrefix));
        if (object.hasNonNull("name")) {
            data.put("key", object.get("name").asText());
        }
        long size = -1;
        try {
            size = Long.parseLong(object.path("size").asText("-1"));
        } catch (NumberFormatException ignored) {
            // leave the size unknown
        }
        data.put("size", size);
        Map<String, String> attributes = new HashMap<>();
        if (object.hasNonNull("contentType")) {
            attributes.put("contentType", object.get("contentType").asText());
        }
        return new Event(data.toString(),
                new EventMetadata(headers.get("ce-id"), headers.get("ce-source"), time(headers.get("ce-time")), 0, attributes));
    }

    /**
     * The name of a resource without the name prefix of the deployment
     * ({@code cloudhopper_name_prefix}); names without it, such as existing buckets, stay as
     * they are.
     */
    static String withoutNamePrefix(String name, String prefix) {
        return name != null && prefix != null && !prefix.isEmpty() && name.startsWith(prefix)
                ? name.substring(prefix.length())
                : name;
    }

    private static JsonNode tree(String body) {
        if (body == null || body.isBlank()) {
            return MAPPER.createObjectNode();
        }
        try {
            return MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The Eventarc delivery is not JSON", e);
        }
    }

    private static Instant time(String time) {
        if (time == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(time).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
