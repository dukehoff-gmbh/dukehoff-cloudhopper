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
import eu.cloudhopper.mc.runtime.Headers;
import eu.cloudhopper.mc.runtime.HttpReply;
import eu.cloudhopper.mc.runtime.RequestBodies;
import com.google.cloud.functions.HttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import eu.cloudhopper.mc.runtime.HandlerContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.reflect.TypeToken;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.cloudhopper.mc.runtime.EventHandlerContext;
import eu.cloudhopper.mc.runtime.EventMetadata;
import eu.cloudhopper.mc.runtime.StorageEvent;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Abstract base class for GCP HTTP-triggered functions that delegate execution
 * to a cloud-neutral {@link CloudRequestHandler}.
 * <p>
 * This wrapper handles JSON input parsing, output serialization, and context
 * adaptation for Google Cloud Functions.
 *
 * @param <I> the input type
 * @param <O> the output type
 */
public abstract class GcpCloudFunctionRequestHandler<I, O> implements HttpFunction {

    /** The CloudEvent type Eventarc sets for Pub/Sub messages. */
    private static final String PUBSUB_MESSAGE_PUBLISHED = "google.cloud.pubsub.topic.v1.messagePublished";

    /** The CloudEvent type Eventarc sets for objects created or overwritten in Cloud Storage. */
    private static final String STORAGE_OBJECT_FINALIZED = "google.cloud.storage.object.v1.finalized";

    /**
     * The CloudEvent type the push gateway sets when a browser connects or disconnects
     * ({@code @EventTrigger(source = PUSH)}); the body is the {@link eu.cloudhopper.mc.runtime.PushEvent}.
     */
    public static final String PUSH_EVENT = "eu.cloudhopper.push.v1.event";

    private static final Logger LOG = Logger.getLogger(GcpCloudFunctionRequestHandler.class.getName());

    /** The CORS policy of the deployment (cloudhopper_cors), {@code null} without one. */
    private static final eu.cloudhopper.mc.runtime.CorsPolicy CORS =
            eu.cloudhopper.mc.runtime.CorsPolicy.fromEnvironment().orElse(null);

    private final CloudRequestHandler<I, O> handler;
    private final Type inputType;

    /**
     * Bodies, replies and queue messages, as on the other targets (Jackson). Unknown properties
     * in a body are ignored, as on springboot-http and as on GCP before.
     */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * Constructs a new request handler for GCP Cloud Functions.
     *
     * @param handler the Cloudhopper handler that contains the actual logic
     * @param typeToken the input type token used for generic deserialization
     */
    protected GcpCloudFunctionRequestHandler(CloudRequestHandler<I, O> handler, TypeToken<I> typeToken) {
        this.handler = handler;
        this.inputType = typeToken.getType();
    }

    /**
     * Entry point for the HTTP function. Parses the input, delegates to the
     * handler, and writes the JSON output.
     *
     * @param request the incoming HTTP request
     * @param response the HTTP response to be written
     * @throws IOException if parsing or writing fails
     */
    @Override
    public void service(HttpRequest request, HttpResponse response) throws IOException {
        if (cors(request, response, CORS)) {
            return;
        }
        try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(null)) {
            serve(request, response);
        }
    }

    /**
     * CORS behind the API Gateway, which passes the browser's preflights through: answers a
     * preflight without calling the function, and adds the CORS headers of the request's origin.
     *
     * @return whether the request was a preflight and is answered
     */
    static boolean cors(HttpRequest request, HttpResponse response, eu.cloudhopper.mc.runtime.CorsPolicy cors) {
        Map<String, String> headers = Headers.ofFirstValues(request.getHeaders());
        if (eu.cloudhopper.mc.runtime.CorsPolicy.isPreflight(request.getMethod(), headers)) {
            response.setStatusCode(204);
            if (cors != null) {
                cors.preflightHeaders(headers).forEach(response::appendHeader);
            }
            return true;
        }
        if (cors != null) {
            cors.responseHeaders(headers.get("Origin")).forEach(response::appendHeader); // case-insensitive map
        }
        return false;
    }

    private void serve(HttpRequest request, HttpResponse response) throws IOException {
        if (PUBSUB_MESSAGE_PUBLISHED.equals(request.getFirstHeader("ce-type").orElse(null))) {
            handlePubSubEvent(request, response);
            return;
        }
        if (STORAGE_OBJECT_FINALIZED.equals(request.getFirstHeader("ce-type").orElse(null))) {
            handleStorageEvent(request, response);
            return;
        }
        if (PUSH_EVENT.equals(request.getFirstHeader("ce-type").orElse(null))) {
            handlePushEvent(request, response);
            return;
        }
        I input;
        try {
            input = parseInput(request);
        } catch (RuntimeException e) {
            write(response, HttpReply.invalidBody());
            return;
        }

        Map<String, String> queryParams = new HashMap<>();
        request.getQueryParameters().forEach((key, valueList) -> {
            if (valueList != null && !valueList.isEmpty()) {
                queryParams.put(key, valueList.get(0));
            }
        });

        Map<String, String> pathParams = Collections.emptyMap();
        String routePattern = getRoutePattern();
        
        if (routePattern != null && !routePattern.isBlank()) {
            pathParams = extractPathParams(request.getPath(), routePattern);
        }

        HttpReply reply;
        try {
            O output = handler.handleRequest(input, pathParams, queryParams,
                    headers(request, routePattern != null && !routePattern.isBlank()), new GcpContextAdapter(request));
            reply = HttpReply.of(output, GcpCloudFunctionRequestHandler::json);
        } catch (RuntimeException e) {
            reply = HttpReply.of(e);
            if (reply.logMessage() != null) {
                LOG.log(Level.SEVERE, reply.logMessage(), e);
            }
        }
        write(response, reply);
    }

    /**
     * Handles a Pub/Sub message delivered by Eventarc (queue triggers). The body is the push
     * envelope {@code {"message": {"data": <base64>, "attributes": {...}, "messageId": ...,
     * "publishTime": ...}, "subscription": ...}}. An exception makes the framework answer with an
     * error status, so that Pub/Sub delivers the message again.
     */
    private void handlePubSubEvent(HttpRequest request, HttpResponse response) throws IOException {
        String body = new String(body(request), StandardCharsets.UTF_8);
        JsonObject envelope = JsonParser.parseString(body).getAsJsonObject();
        JsonObject message = envelope.has("message") ? envelope.getAsJsonObject("message") : new JsonObject();

        String data = message.has("data") && !message.get("data").isJsonNull()
                ? new String(Base64.getDecoder().decode(message.get("data").getAsString()), StandardCharsets.UTF_8)
                : null;

        Map<String, String> attributes = new HashMap<>();
        if (message.has("attributes") && message.get("attributes").isJsonObject()) {
            message.getAsJsonObject("attributes").entrySet()
                    .forEach(e -> attributes.put(e.getKey(), e.getValue().getAsString()));
        }
        String id = message.has("messageId") ? message.get("messageId").getAsString()
                : request.getFirstHeader("ce-id").orElse(null);
        Instant time = null;
        String publishTime = message.has("publishTime") ? message.get("publishTime").getAsString()
                : request.getFirstHeader("ce-time").orElse(null);
        if (publishTime != null) {
            try {
                time = Instant.parse(publishTime);
            } catch (DateTimeParseException ignored) {
                // leave the time unknown
            }
        }
        // only set when the subscription has a dead-letter policy
        int attempt = envelope.has("deliveryAttempt") ? envelope.get("deliveryAttempt").getAsInt() : 0;
        String source = request.getFirstHeader("ce-source").orElse(null);

        EventMetadata meta = new EventMetadata(id, source, time, attempt, attributes);
        handler.handleRequest(parseData(data), new EventHandlerContext(new GcpContextAdapter(request), meta));
        response.setStatusCode(204);
    }

    /**
     * Handles an object-finalized event from Cloud Storage delivered by Eventarc (storage
     * triggers). The body is the object resource {@code {"bucket": ..., "name": ...,
     * "size": "123", "contentType": ...}}. An exception makes the framework answer with an error
     * status, so that the event is delivered again.
     */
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

    @SuppressWarnings("unchecked")
    private void handleStorageEvent(HttpRequest request, HttpResponse response) throws IOException {
        String body = new String(body(request), StandardCharsets.UTF_8);
        JsonObject object = JsonParser.parseString(body).getAsJsonObject();

        String bucket = object.has("bucket") ? object.get("bucket").getAsString() : null;
        String name = object.has("name") ? object.get("name").getAsString() : null;
        long size = -1;
        if (object.has("size")) {
            try {
                size = Long.parseLong(object.get("size").getAsString());
            } catch (NumberFormatException ignored) {
                // leave the size unknown
            }
        }
        // the function sees the bucket under its name in @EventTrigger, without the deployment's prefix
        StorageEvent storageEvent = new StorageEvent(withoutNamePrefix(bucket, System.getenv("CLOUDHOPPER_NAME_PREFIX")),
                name, size, StorageEvent.Kind.CREATED);

        Instant time = null;
        String eventTime = request.getFirstHeader("ce-time").orElse(null);
        if (eventTime != null) {
            try {
                time = Instant.parse(eventTime);
            } catch (DateTimeParseException ignored) {
                // leave the time unknown
            }
        }
        Map<String, String> attributes = new HashMap<>();
        if (object.has("contentType") && !object.get("contentType").isJsonNull()) {
            attributes.put("contentType", object.get("contentType").getAsString());
        }
        EventMetadata meta = new EventMetadata(request.getFirstHeader("ce-id").orElse(null),
                request.getFirstHeader("ce-source").orElse(null), time, 0, attributes);
        I input = inputType == StorageEvent.class ? (I) storageEvent : null;
        handler.handleRequest(input, new EventHandlerContext(new GcpContextAdapter(request), meta));
        response.setStatusCode(204);
    }

    /**
     * Handles a connect or disconnect the push gateway reports. An exception makes the framework
     * answer with an error status; the gateway does not repeat the call.
     */
    private void handlePushEvent(HttpRequest request, HttpResponse response) throws IOException {
        Instant time = null;
        String eventTime = request.getFirstHeader("ce-time").orElse(null);
        if (eventTime != null) {
            try {
                time = Instant.parse(eventTime);
            } catch (DateTimeParseException ignored) {
                // leave the time unknown
            }
        }
        EventMetadata meta = new EventMetadata(request.getFirstHeader("ce-id").orElse(null),
                request.getFirstHeader("ce-source").orElse(null), time, 1, Map.of());
        handler.handleRequest(parseData(new String(body(request), StandardCharsets.UTF_8)),
                new EventHandlerContext(new GcpContextAdapter(request), meta));
        response.setStatusCode(204);
    }

    @SuppressWarnings("unchecked")
    private I parseData(String data) {
        if (data == null || inputType == Void.class) {
            return null;
        }
        if (inputType == String.class) {
            return (I) data;
        }
        return parse(data, inputType);
    }

    /**
     * The request body as the input type: unchanged for a {@code byte[]} or {@code String}
     * parameter ({@link RequestBodies}), otherwise parsed as JSON.
     *
     * @param request the incoming HTTP request
     * @return the deserialized input
     * @throws IOException if the request body is invalid
     */
    @SuppressWarnings("unchecked")
    private I parseInput(HttpRequest request) throws IOException {
        byte[] body = body(request);
        if (RequestBodies.isRaw(inputType)) {
            return (I) RequestBodies.raw(body, inputType);
        }
        return parse(new String(body, StandardCharsets.UTF_8), inputType);
    }

    /** The request body as it was sent. */
    private static byte[] body(HttpRequest request) throws IOException {
        try (java.io.InputStream in = request.getInputStream()) {
            return in.readAllBytes();
        }
    }

    /**
     * A body or queue message as the given type; an empty or blank one is {@code null}.
     *
     * @throws IllegalArgumentException if it is not JSON of the type
     */
    static <T> T parse(String body, Type type) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(body, MAPPER.getTypeFactory().constructType(type));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Not JSON of " + type.getTypeName(), e);
        }
    }

    /** A result as JSON. */
    static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the result as JSON", e);
        }
    }

    /**
     * Writes the answer of the function.
     *
     * @param response the HTTP response
     * @param reply    status, headers and body
     * @throws IOException if writing fails
     */
    private static void write(HttpResponse response, HttpReply reply) throws IOException {
        response.setStatusCode(reply.status());
        reply.headers().forEach((name, value) -> {
            if (HttpReply.CONTENT_TYPE.equalsIgnoreCase(name)) {
                response.setContentType(value);
            } else {
                response.appendHeader(name, value);
            }
        });
        if (reply.body() != null) {
            BufferedWriter writer = response.getWriter();
            writer.write(reply.body());
        }
    }

    /**
     * The request headers. Behind the API Gateway, {@code Authorization} carries the gateway's own
     * token for the function; the gateway moves the client's to {@code X-Forwarded-Authorization}.
     */
    static Map<String, String> headers(HttpRequest request, boolean behindGateway) {
        Map<String, String> headers = Headers.ofFirstValues(request.getHeaders());
        if (!behindGateway) {
            return headers;
        }
        Map<String, String> result = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        result.putAll(headers);
        result.remove("Authorization");
        String forwarded = headers.get("X-Forwarded-Authorization");
        if (forwarded != null) {
            result.put("Authorization", forwarded);
        }
        return Collections.unmodifiableMap(result);
    }

    private Map<String, String> extractPathParams(String actualPath, String routePattern) {
        String[] actualParts = actualPath.replaceAll("^/+", "").split("/");
        String[] routeParts = routePattern.replaceAll("^/+", "").split("/");

        Map<String, String> pathParams = new HashMap<>();
        for (int i = 0; i < Math.min(routeParts.length, actualParts.length); i++) {
            if (routeParts[i].startsWith("{") && routeParts[i].endsWith("}")) {
                String name = routeParts[i].substring(1, routeParts[i].length() - 1);
                pathParams.put(name, actualParts[i]);
            }
        }
        return pathParams;
    }

    /**
     * Should return the route pattern (e.g., "/hello/{id}").This is used to
     * extract path parameters from the incoming URL.
     *
     * @return the route pattern
     */
    protected abstract String getRoutePattern();

    /**
     * Adapter that maps the GCP {@link HttpRequest} to Cloudhopper’s
     * {@link HandlerContext}.
     */
    private static class GcpContextAdapter implements HandlerContext {

        private final HttpRequest request;
        private final boolean coldStart = eu.cloudhopper.mc.runtime.RuntimeEnvironment.nextInvocationIsColdStart();

        /**
         * Creates a new context adapter.
         *
         * @param request the GCP HTTP request
         */
        public GcpContextAdapter(HttpRequest request) {
            this.request = request;
        }

        @Override
        public boolean isColdStart() {
            return coldStart;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getRequestId() {
            return request.getFirstHeader("X-Cloud-Trace-Context").orElse(null);
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getFunctionName() {
            return System.getenv("K_SERVICE");
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getFunctionVersion() {
            return System.getenv("K_REVISION");
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getInvokedFunctionArn() {
            return null; // Not available on GCP
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getLogGroupName() {
            return null; // Not available on GCP
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getLogStreamName() {
            return null; // Not available on GCP
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public long getRemainingTimeInMillis() {
           String mem = System.getenv("FUNCTION_TIMEOUT_SECONDS");
            if (mem == null || mem.isBlank()) {
                return -1; // or a default, or throw a meaningful exception
            }
            return Integer.parseInt(mem)*1000;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public int getMemoryLimitInMB() {
            String mem = System.getenv("FUNCTION_MEMORY_MB");
            if (mem == null || mem.isBlank()) {
                return -1; // or a default, or throw a meaningful exception
            }
            return Integer.parseInt(mem);
        }
    }
}
