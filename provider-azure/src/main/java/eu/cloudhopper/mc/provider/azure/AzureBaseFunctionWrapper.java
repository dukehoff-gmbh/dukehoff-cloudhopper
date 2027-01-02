package eu.cloudhopper.mc.provider.azure;

/*-
 * #%L
 * provider-azure - a library from the "Cloudhopper" project.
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
import com.microsoft.azure.functions.*;
import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import eu.cloudhopper.mc.runtime.HandlerContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import eu.cloudhopper.mc.runtime.EventHandlerContext;
import eu.cloudhopper.mc.runtime.EventMetadata;
import eu.cloudhopper.mc.runtime.StorageEvent;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Abstract base class used by generated Azure Functions to invoke
 * vendor-neutral {@link CloudRequestHandler} implementations.
 * <p>
 * This wrapper handles input parsing, context adaptation, and response
 * formatting for both HTTP-triggered and timer-triggered Azure Functions.
 *
 * @param <I> the input type
 * @param <O> the output type
 */
public abstract class AzureBaseFunctionWrapper<I, O> {

    /**
     * The wrapped Cloudhopper handler implementation.
     */
    protected final CloudRequestHandler<I, O> handler;

    /**
     * The Java type of the input payload, used for JSON deserialization.
     */
    protected final Type inputType;

    /**
     * The Jackson object mapper used for parsing and serializing JSON.
     */
    /** Ignores properties the input type does not have, like Spring and the other targets. */
    protected final ObjectMapper objectMapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * Constructs a new Azure function wrapper.
     *
     * @param handler the Cloudhopper handler to delegate to
     * @param inputType the expected input type, used for deserialization
     */
    protected AzureBaseFunctionWrapper(CloudRequestHandler<I, O> handler, Type inputType) {
        this.handler = handler;
        this.inputType = inputType;
    }

    /**
     * Handles HTTP requests by parsing the input body, invoking the handler,
     * and returning a JSON response.
     *
     * @param request the incoming HTTP request
     * @param context the Azure execution context
     * @return the HTTP response message
     */
    protected HttpResponseMessage handleRequest(HttpRequestMessage<?> request, ExecutionContext context) {
        return handleRequest(request, context, null);
    }

    /**
     * Handles HTTP requests by parsing the input body, invoking the handler,
     * and returning a JSON response.
     *
     * @param request the incoming HTTP request
     * @param context the Azure execution context
     * @param routePattern the pattern with path params, e.g /hello/{id}
     * @return the HTTP response message
     */
    protected HttpResponseMessage handleRequest(HttpRequestMessage<?> request, ExecutionContext context, String routePattern) {
        try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(invocationFunctionId(context))) {
            return handleHttp(request, context, routePattern);
        }
    }

    private HttpResponseMessage handleHttp(HttpRequestMessage<?> request, ExecutionContext context, String routePattern) {
        I input = null;
        if (expectsRequestBody(request)) {
            try {
                input = parseInput(request);
            } catch (Exception e) {
                return createResponse(request, HttpReply.invalidBody());
            }
        }
        HttpReply reply;
        try {
            Map<String, String> pathParams = routePattern != null
                    ? extractPathParams(request, routePattern)
                    : Collections.emptyMap();
            O output = handler.handleRequest(input, pathParams, queryParams(request),
                    Headers.of(request.getHeaders()), new AzureContextAdapter(context));
            reply = HttpReply.of(output, this::json);
        } catch (Exception e) {
            reply = HttpReply.of(e);
            if (reply.logMessage() != null) {
                Logger.getLogger(AzureBaseFunctionWrapper.class.getName()).log(Level.SEVERE, reply.logMessage(), e);
            }
        }
        return createResponse(request, reply);
    }

    /**
     * The query parameters of the request. The Functions host leaves out a
     * parameter without a value, as {@code page} in {@code ?page=}: the names
     * in the raw query string that the host dropped come back here with an
     * empty value, so an empty parameter is not mistaken for an absent one.
     */
    static Map<String, String> queryParams(HttpRequestMessage<?> request) {
        Map<String, String> hostParams = request.getQueryParameters() != null
                ? request.getQueryParameters()
                : Collections.emptyMap();
        String rawQuery = request.getUri() != null ? request.getUri().getRawQuery() : null;
        if (rawQuery == null || rawQuery.isEmpty()) {
            return hostParams;
        }
        Map<String, String> params = new HashMap<>(hostParams);
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String rawName = eq < 0 ? pair : pair.substring(0, eq);
            if (rawName.isEmpty()) {
                continue;
            }
            String name;
            try {
                name = URLDecoder.decode(rawName, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                continue;
            }
            params.putIfAbsent(name, "");
        }
        return params;
    }

    private boolean expectsRequestBody(HttpRequestMessage<?> request) {
        HttpMethod method = request.getHttpMethod();
        return method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH;
    }

    /**
     * Extract the path params by using the routePattern as a template for
     * extracting the ids and the coresponding values
     *
     * @param request
     * @param routePattern
     * @return a map of param id -> param value
     */
    protected Map<String, String> extractPathParams(HttpRequestMessage<?> request, String routePattern) {
        String actualPath = request.getUri().getPath().replaceFirst("^/api/","").replaceFirst("^/+", "");
        String normalizedRoutePattern = routePattern.replaceFirst("^/+", "");

        String[] routeParts = normalizedRoutePattern.split("/");
        String[] pathParts = actualPath.split("/");

        Map<String, String> pathParams = new HashMap<>();

        if (routeParts.length != pathParts.length) {
            throw new IllegalArgumentException("Path mismatch: expected " + routeParts.length + " parts, but got " + pathParts.length);
        }

        for (int i = 0; i < routeParts.length; i++) {
            if (routeParts[i].startsWith("{") && routeParts[i].endsWith("}")) {
                String name = routeParts[i].substring(1, routeParts[i].length() - 1);
                pathParams.put(name, pathParts[i]);
            } else {
                // Azure Functions matches routes regardless of case
                if (!routeParts[i].equalsIgnoreCase(pathParts[i])) {
                    throw new IllegalArgumentException("Path mismatch at segment " + i + ": expected '" + routeParts[i] + "' but got '" + pathParts[i] + "'");
                }
            }
        }

        return pathParams;
    }

    /**
     * Handles scheduled (timer-triggered) function invocations.
     *
     * @param context the Azure execution context
     */
    protected void handleScheduledRequest(ExecutionContext context) {
        try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(invocationFunctionId(context))) {
            handler.handleRequest(null, new AzureContextAdapter(context));
        } catch (Exception e) {
            context.getLogger().severe("Error in scheduled request: " + e.getMessage());
        }
    }

    /**
     * Handles one message from a storage queue (queue-triggered function invocations).
     * <p>
     * An exception is passed on, so that the Functions host delivers the message again; after
     * five attempts it moves the message to the {@code <queue>-poison} queue.
     *
     * @param message       the message body
     * @param id            the message id
     * @param dequeueCount  how often the message has been delivered, starting at 1
     * @param insertionTime when the message was added to the queue, as sent by the host
     * @param queueName     the name of the queue
     * @param context       the Azure execution context
     */
    protected void handleQueueMessage(String message, String id, long dequeueCount, String insertionTime,
                                      String queueName, ExecutionContext context) {
        I input;
        try {
            input = parseBody(message);
        } catch (IOException e) {
            throw new IllegalArgumentException("Queue message " + id + " is not valid JSON for " + inputType, e);
        }
        EventMetadata meta = new EventMetadata(id, queueName, parseTime(insertionTime), (int) dequeueCount, null);
        try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(invocationFunctionId(context))) {
            handler.handleRequest(input, new EventHandlerContext(new AzureContextAdapter(context), meta));
        }
    }

    /**
     * Handles a "blob created" event that Event Grid put on a storage queue (Event Grid schema),
     * by invoking the function with a {@link StorageEvent}. If the function throws, the exception
     * propagates and the queue delivers the event again.
     *
     * @param message      the queue message: one Event Grid event as JSON
     * @param dequeueCount how often the message has been delivered
     * @param context      the Azure execution context
     */
    @SuppressWarnings("unchecked")
    protected void handleBlobCreatedEvent(String message, long dequeueCount, ExecutionContext context) {
        JsonNode node;
        try {
            String json = message.trim();
            if (!json.startsWith("{") && !json.startsWith("[")) {
                // tolerate an additional Base64 layer
                json = new String(Base64.getDecoder().decode(json), StandardCharsets.UTF_8);
            }
            node = objectMapper.readTree(json);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Storage event is not an Event Grid event: " + message, e);
        }
        for (JsonNode event : node.isArray() ? node : java.util.List.of(node)) {
            // subject: /blobServices/default/containers/<container>/blobs/<blob name>
            String subject = event.path("subject").asText();
            String marker = "/containers/";
            int c = subject.indexOf(marker);
            int b = subject.indexOf("/blobs/");
            if (c < 0 || b < c) {
                throw new IllegalArgumentException("Unexpected storage event subject: " + subject);
            }
            String container = subject.substring(c + marker.length(), b);
            String blob = subject.substring(b + "/blobs/".length());
            long size = event.path("data").path("contentLength").asLong(-1);
            StorageEvent storageEvent = new StorageEvent(container, blob, size, StorageEvent.Kind.CREATED);

            Map<String, String> attributes = new HashMap<>();
            attributes.put("eventType", event.path("eventType").asText());
            if (event.path("data").hasNonNull("contentType")) {
                attributes.put("contentType", event.path("data").path("contentType").asText());
            }
            EventMetadata meta = new EventMetadata(event.path("id").asText(null), event.path("topic").asText(null),
                    parseTime(event.path("eventTime").asText(null)), (int) dequeueCount, attributes);
            I input = inputType == StorageEvent.class ? (I) storageEvent : null;
            try (eu.cloudhopper.mc.runtime.Invocations.Invocation invocation = eu.cloudhopper.mc.runtime.Invocations.start(invocationFunctionId(context))) {
                handler.handleRequest(input, new EventHandlerContext(new AzureContextAdapter(context), meta));
            }
        }
    }

    /** The function ID of an invocation, from the name of the Azure function. */
    private static String invocationFunctionId(ExecutionContext context) {
        return context == null ? null : functionId(context.getFunctionName());
    }

    private static Instant parseTime(String time) {
        if (time == null) {
            return null;
        }
        String t = time.trim();
        if (t.startsWith("\"") && t.endsWith("\"") && t.length() > 1) {
            t = t.substring(1, t.length() - 1);
        }
        try {
            return OffsetDateTime.parse(t).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private I parseBody(String body) throws IOException {
        if (body == null || inputType == Void.class) {
            return null;
        }
        if (inputType == String.class) {
            return (I) body;
        }
        JavaType javaType = objectMapper.getTypeFactory().constructType(inputType);
        return objectMapper.readValue(body, javaType);
    }

    /**
     * The input from the request body: unchanged for a {@code byte[]} or {@code String} parameter
     * ({@link RequestBodies}), otherwise parsed as JSON with Jackson.
     *
     * @param request the HTTP request
     * @return the deserialized input
     * @throws IOException if the payload is invalid
     */
    @SuppressWarnings("unchecked")
    private I parseInput(HttpRequestMessage<?> request) throws IOException {
        byte[] body = bodyBytes(request.getBody());
        if (RequestBodies.isRaw(inputType)) {
            return (I) RequestBodies.raw(body, inputType);
        }
        if (body == null) {
            return null;
        }
        String text = new String(body, StandardCharsets.UTF_8);
        if (text.isBlank()) {
            return null;
        }
        JavaType javaType = objectMapper.getTypeFactory().constructType(inputType);
        return objectMapper.readValue(text, javaType);
    }

    /**
     * The bytes of a request body. The HTTP binding passes it as a string: the Functions host
     * sends text and JSON bodies unchanged, but decodes other content (e.g.
     * {@code application/octet-stream}) as UTF-8, and the Java worker cannot bind one parameter to
     * both. So {@code byte[]} bodies are exact for text, JSON and form data only.
     */
    static byte[] bodyBytes(Object body) {
        if (body instanceof java.util.Optional<?> optional) {
            body = optional.orElse(null);
        }
        if (body instanceof byte[] bytes) {
            return bytes;
        }
        if (body instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        return null;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the result as JSON", e);
        }
    }

    /**
     * Writes the answer of the function.
     *
     * @param request the original HTTP request
     * @param reply   status, headers and body
     * @return the response
     */
    private static HttpResponseMessage createResponse(HttpRequestMessage<?> request, HttpReply reply) {
        HttpResponseMessage.Builder builder = request.createResponseBuilder(HttpStatusType.custom(reply.status()));
        reply.headers().forEach(builder::header);
        if (reply.body() != null) {
            builder.body(reply.body());
        }
        return builder.build();
    }

    /**
     * Adapter that translates Azure's {@link ExecutionContext} to Cloudhopper's
     * {@link HandlerContext}.
     */
    /**
     * @param azureFunctionName the name of an Azure function: the function ID, for the entry points
     *                          other than the HTTP one with the suffix {@code _api},
     *                          {@code _event} or {@code _scheduled}
     * @return the function ID
     */
    static String functionId(String azureFunctionName) {
        if (azureFunctionName == null) {
            return null;
        }
        for (String suffix : new String[] {"_api", "_event", "_scheduled"}) {
            if (azureFunctionName.endsWith(suffix)) {
                return azureFunctionName.substring(0, azureFunctionName.length() - suffix.length());
            }
        }
        return azureFunctionName;
    }

    private static class AzureContextAdapter implements HandlerContext {

        private final ExecutionContext context;
        private final boolean coldStart = eu.cloudhopper.mc.runtime.RuntimeEnvironment.nextInvocationIsColdStart();

        /**
         * Creates a new context adapter.
         *
         * @param context the Azure execution context
         */
        public AzureContextAdapter(ExecutionContext context) {
            this.context = context;
        }

        @Override
        public boolean isColdStart() {
            return coldStart;
        }

        /** The function ID: the name of the Azure function without the suffix of its entry point. */
        @Override
        public String getFunctionId() {
            return functionId(context.getFunctionName());
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getRequestId() {
            return context.getInvocationId();
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getFunctionName() {
            return context.getFunctionName();
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getFunctionVersion() {
            return System.getenv("FUNCTIONS_EXTENSION_VERSION");
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public long getRemainingTimeInMillis() {
            return -1; // Not available in Azure
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public int getMemoryLimitInMB() {
            return Integer.parseInt(System.getenv("WEBSITE_MEMORY_LIMIT_MB"));
        }
    }
}
