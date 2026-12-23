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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.cloudhopper.mc.runtime.PushException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The connections of the push channels in DynamoDB. The table has the string key {@code pk} and
 * the string sort key {@code sk}:
 * <ul>
 * <li>a topic item per topic of a connection: {@code pk = t#<channel>/<topic>},
 * {@code sk = <connection ID>}, so that {@code send} finds the connections of a topic with one
 * query;</li>
 * <li>a connection item: {@code pk = c#<connection ID>}, {@code sk = c}, with channel, subject and
 * topics, so that a disconnect finds its topic items.</li>
 * </ul>
 * Every item has the attribute {@code at} (connected, seconds since the epoch) and {@code ttl}
 * (when DynamoDB removes it, after the longest connection API Gateway allows).
 */
class PushConnections {

    /** API Gateway closes a WebSocket connection after 2 hours; the items live a little longer. */
    static final Duration LIFETIME = Duration.ofHours(2).plusMinutes(5);
    /** At most 25 items per BatchWriteItem. */
    private static final int BATCH = 25;
    private static final int ATTEMPTS = 4;

    private final ObjectMapper mapper;
    private final AwsApi api;
    private final URI endpoint;
    private final String table;

    PushConnections(ObjectMapper mapper, AwsApi api, URI endpoint, String table) {
        this.mapper = mapper;
        this.api = api;
        this.endpoint = endpoint;
        this.table = table;
    }

    /** The endpoint of DynamoDB in a region. */
    static URI endpoint(String region) {
        return URI.create("https://dynamodb." + region + ".amazonaws.com" + (region.startsWith("cn-") ? ".cn" : "") + "/");
    }

    /** A stored connection. */
    record Connection(String id, String channel, String subject, List<String> topics, long connectedAt) {
    }

    /** A connection of a topic, as {@link #ofTopic} finds it. */
    record Listener(String connectionId, long connectedAt) {
    }

    static String topicKey(String channel, String topic) {
        return "t#" + channel + "/" + topic;
    }

    static String connectionKey(String connectionId) {
        return "c#" + connectionId;
    }

    /** Stores a connection and its topics. */
    void add(Connection connection) {
        long ttl = connection.connectedAt() + LIFETIME.toSeconds();
        List<ObjectNode> items = new ArrayList<>();
        for (String topic : connection.topics()) {
            ObjectNode item = item(topicKey(connection.channel(), topic), connection.id(), connection.connectedAt(), ttl);
            items.add(item);
        }
        ObjectNode item = item(connectionKey(connection.id()), "c", connection.connectedAt(), ttl);
        item.putObject("channel").put("S", connection.channel());
        if (connection.subject() != null) {
            item.putObject("subject").put("S", connection.subject());
        }
        ArrayNode topics = item.putObject("topics").putArray("L");
        connection.topics().forEach(t -> topics.addObject().put("S", t));
        items.add(item);
        write(items, "PutRequest", "Item");
    }

    /** The connection, or null if it is not stored (any more). */
    Connection get(String connectionId) {
        ObjectNode request = mapper.createObjectNode().put("TableName", table).put("ConsistentRead", true);
        ObjectNode key = request.putObject("Key");
        key.putObject("pk").put("S", connectionKey(connectionId));
        key.putObject("sk").put("S", "c");
        JsonNode item = call("GetItem", request).path("Item");
        if (item.isMissingNode() || item.isEmpty()) {
            return null;
        }
        List<String> topics = new ArrayList<>();
        item.path("topics").path("L").forEach(t -> topics.add(t.path("S").asText()));
        String subject = item.path("subject").path("S").asText(null);
        return new Connection(connectionId, item.path("channel").path("S").asText(), subject, topics,
                item.path("at").path("N").asLong());
    }

    /** Removes a connection and its topic items. */
    void remove(Connection connection) {
        List<ObjectNode> keys = new ArrayList<>();
        for (String topic : connection.topics()) {
            keys.add(key(topicKey(connection.channel(), topic), connection.id()));
        }
        keys.add(key(connectionKey(connection.id()), "c"));
        write(keys, "DeleteRequest", "Key");
    }

    /** Removes one topic item, e.g. of a connection that is gone. */
    void removeTopic(String channel, String topic, String connectionId) {
        ObjectNode request = mapper.createObjectNode().put("TableName", table);
        request.set("Key", key(topicKey(channel, topic), connectionId));
        call("DeleteItem", request);
    }

    /** Hands the connections of a topic to the consumer, page by page. */
    void ofTopic(String channel, String topic, Consumer<Listener> consumer) {
        JsonNode start = null;
        do {
            ObjectNode request = mapper.createObjectNode().put("TableName", table)
                    .put("KeyConditionExpression", "pk = :pk")
                    .put("ProjectionExpression", "sk, #at");
            request.putObject("ExpressionAttributeNames").put("#at", "at");
            request.putObject("ExpressionAttributeValues").putObject(":pk").put("S", topicKey(channel, topic));
            if (start != null) {
                request.set("ExclusiveStartKey", start);
            }
            JsonNode page = call("Query", request);
            page.path("Items").forEach(item -> consumer.accept(
                    new Listener(item.path("sk").path("S").asText(), item.path("at").path("N").asLong())));
            start = page.get("LastEvaluatedKey");
        } while (start != null && !start.isEmpty());
    }

    private ObjectNode item(String pk, String sk, long connectedAt, long ttl) {
        ObjectNode item = key(pk, sk);
        item.putObject("at").put("N", Long.toString(connectedAt));
        item.putObject("ttl").put("N", Long.toString(ttl));
        return item;
    }

    private ObjectNode key(String pk, String sk) {
        ObjectNode key = mapper.createObjectNode();
        key.putObject("pk").put("S", pk);
        key.putObject("sk").put("S", sk);
        return key;
    }

    /** BatchWriteItem in batches of 25, again with the items DynamoDB did not process. */
    private void write(List<ObjectNode> entries, String requestType, String field) {
        for (int from = 0; from < entries.size(); from += BATCH) {
            ArrayNode requests = mapper.createArrayNode();
            for (ObjectNode entry : entries.subList(from, Math.min(entries.size(), from + BATCH))) {
                requests.addObject().putObject(requestType).set(field, entry);
            }
            for (int attempt = 1; ; attempt++) {
                ObjectNode request = mapper.createObjectNode();
                request.putObject("RequestItems").set(table, requests);
                JsonNode unprocessed = call("BatchWriteItem", request).path("UnprocessedItems").path(table);
                if (unprocessed.isMissingNode() || unprocessed.isEmpty()) {
                    break;
                }
                if (attempt >= ATTEMPTS) {
                    throw new PushException("DynamoDB did not write " + unprocessed.size() + " item(s) of the push"
                            + " connections to table " + table);
                }
                requests = (ArrayNode) unprocessed;
                pause(attempt);
            }
        }
    }

    /** One call, retried on throttling, server errors and I/O errors. */
    private JsonNode call(String action, ObjectNode request) {
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(request);
        } catch (IOException e) {
            throw new PushException("Cannot write the request for table " + table, e);
        }
        Map<String, String> headers = Map.of("Content-Type", "application/x-amz-json-1.0",
                "X-Amz-Target", "DynamoDB_20120810." + action);
        String lastError = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                HttpResponse<String> response = api.post(endpoint, "dynamodb", headers, body);
                if (response.statusCode() == 200) {
                    return mapper.readTree(response.body().isEmpty() ? "{}" : response.body());
                }
                lastError = response.statusCode() + " " + response.body();
                boolean throttled = response.body().contains("ThrottlingException")
                        || response.body().contains("ProvisionedThroughputExceededException")
                        || response.body().contains("RequestLimitExceeded");
                if (response.statusCode() < 500 && !throttled) {
                    break;
                }
            } catch (IOException e) {
                lastError = e.toString();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PushException("Interrupted while calling DynamoDB for table " + table, e);
            }
            if (attempt < ATTEMPTS) {
                pause(attempt);
            }
        }
        throw new PushException("DynamoDB " + action + " on the push connections table " + table + " failed: " + lastError);
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(50L << (2 * (attempt - 1)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PushException("Interrupted while calling DynamoDB", e);
        }
    }
}
