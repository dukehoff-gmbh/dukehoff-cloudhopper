package eu.cloudhopper.mc.provider.aws;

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

import eu.cloudhopper.mc.runtime.Headers;
import eu.cloudhopper.mc.runtime.HttpReply;
import eu.cloudhopper.mc.runtime.RequestBodies;
import java.io.IOException;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse;
import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Base class for AWS Lambda functions handling APIGatewayV2HTTPEvent from API Gateway v2 (HTTP APIs).
 *
 * @param <I> the input type (JSON body)
 * @param <O> the output type (JSON response)
 */
public abstract class ApiGatewayV2HttpEventHandler<I, O> implements RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {

    private final CloudRequestHandler<I, O> handler;
    private final Class<I> inputClass;
    /** Ignores properties the input type does not have, like Spring and the other targets. */
    private final ObjectMapper objectMapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    protected ApiGatewayV2HttpEventHandler(CloudRequestHandler<I, O> handler, Class<I> inputClass) {
        this.handler = handler;
        this.inputClass = inputClass;
    }

    @Override
    public APIGatewayV2HTTPResponse handleRequest(APIGatewayV2HTTPEvent event, Context awsContext) {
        HttpReply reply;
        I input;
        try {
            input = input(event.getBody(), event.getIsBase64Encoded(), inputClass, objectMapper);
        } catch (LinkageError e) {
            return toResponse(failure(e, awsContext));
        } catch (Exception e) {
            return toResponse(HttpReply.invalidBody());
        }
        try {
            Map<String, String> pathParams = event.getPathParameters() != null
                    ? event.getPathParameters()
                    : Collections.emptyMap();
            Map<String, String> queryParams = event.getQueryStringParameters() != null
                    ? event.getQueryStringParameters()
                    : Collections.emptyMap();
            O output = handler.handleRequest(input, pathParams, queryParams, Headers.of(event.getHeaders()),
                    new AwsContextAdapter(awsContext));
            reply = HttpReply.of(output, this::json);
        } catch (Exception | LinkageError e) {
            // a LinkageError: e.g. missing reachability metadata in a native image
            reply = failure(e, awsContext);
        }
        return toResponse(reply);
    }

    /**
     * Runs the path of a request without the function, so that a SnapStart snapshot contains it
     * loaded and initialized: Jackson for the body type (from an empty object, if that is valid
     * for it) and for JSON results, and the responses of a result, an error and an invalid body.
     */
    void prime() {
        Object body = null;
        try {
            body = objectMapper.readValue("{}", inputClass);
        } catch (Exception e) {
            // not an object type, or one that needs properties: the reader is initialized anyway
        }
        toResponse(HttpReply.of(body != null ? body : Map.of("primed", true), this::json));
        toResponse(HttpReply.of(new IllegalStateException("priming")));
        toResponse(HttpReply.invalidBody());
    }

    /**
     * The function's input from the body of an API Gateway event: unchanged for a {@code byte[]}
     * or {@code String} parameter ({@link RequestBodies}), otherwise parsed as JSON.
     */
    @SuppressWarnings("unchecked")
    static <I> I input(String body, boolean base64Encoded, Class<I> type, ObjectMapper mapper) throws IOException {
        byte[] bytes = body == null ? null
                : base64Encoded ? Base64.getDecoder().decode(body) : body.getBytes(StandardCharsets.UTF_8);
        if (RequestBodies.isRaw(type)) {
            return (I) RequestBodies.raw(bytes, type);
        }
        if (bytes == null) {
            return null;
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.isBlank() ? null : mapper.readValue(text, type);
    }

    private static HttpReply failure(Throwable e, Context context) {
        HttpReply reply = HttpReply.of(e);
        if (reply.logMessage() != null) {
            String hint = reply.isUnexpected() ? HttpReply.nativeImageHint(e) : null;
            context.getLogger().log((hint != null ? hint + "\n" : "") + reply.logMessage() + ": "
                    + ApiGatewayV2HttpEventHandler.stackTrace(e));
        }
        return reply;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the result as JSON", e);
        }
    }

    private static APIGatewayV2HTTPResponse toResponse(HttpReply reply) {
        // CORS is API Gateway's (cors_configuration of the API, from cloudhopper_cors)
        Map<String, String> headers = new HashMap<>(reply.headers());
        APIGatewayV2HTTPResponse response = new APIGatewayV2HTTPResponse();
        response.setStatusCode(reply.status());
        response.setHeaders(headers);
        response.setBody(reply.body());
        return response;
    }

    static String stackTrace(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
