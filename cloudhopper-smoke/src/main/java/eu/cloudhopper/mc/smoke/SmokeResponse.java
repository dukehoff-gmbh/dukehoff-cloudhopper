/*-
 * #%L
 * cloudhopper-smoke - a library from the "Cloudhopper" project.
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
package eu.cloudhopper.mc.smoke;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The answer of a function: status, headers and the body as the function's result type.
 *
 * @param <T> the result type of the function ({@code Void} without a result)
 */
public final class SmokeResponse<T> {

    private final String functionId;
    private final String request;
    private final int status;
    private final Map<String, List<String>> headers;
    private final String rawBody;
    private final ObjectMapper mapper;
    private final JavaType type;

    SmokeResponse(String functionId, String request, int status, Map<String, List<String>> headers, String rawBody,
                  ObjectMapper mapper, JavaType type) {
        this.functionId = functionId;
        this.request = request;
        this.status = status;
        this.headers = headers;
        this.rawBody = rawBody == null ? "" : rawBody;
        this.mapper = mapper;
        this.type = type;
    }

    /** The function ID. */
    public String functionId() {
        return functionId;
    }

    /** The HTTP status. */
    public int status() {
        return status;
    }

    /** All headers, with names as the server sent them. */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /** The first value of a header, ignoring the case of the name. */
    public Optional<String> header(String name) {
        return headers.entrySet().stream().filter(h -> h.getKey().equalsIgnoreCase(name))
                .flatMap(h -> h.getValue().stream()).findFirst();
    }

    /** The body as the server sent it. */
    public String rawBody() {
        return rawBody;
    }

    /**
     * The body as the function's result type; {@code null} for an empty body. A {@code String}
     * result that is not a JSON string (e.g. a CSV) is returned as it is.
     *
     * @throws AssertionError when the body cannot be read as the result type
     */
    @SuppressWarnings("unchecked")
    public T body() {
        if (rawBody.isEmpty() || type.getRawClass() == Void.class) {
            return null;
        }
        if (type.getRawClass() == String.class && !rawBody.startsWith("\"")) {
            return (T) rawBody;
        }
        try {
            return mapper.readValue(rawBody, type);
        } catch (IOException e) {
            throw new AssertionError(this + ": the body is not a " + type.toCanonical() + ": " + e.getMessage(), e);
        }
    }

    /**
     * Fails unless the status is the expected one.
     *
     * @return this response
     */
    public SmokeResponse<T> assertStatus(int expected) {
        if (status != expected) {
            throw new AssertionError(this + ": expected status " + expected);
        }
        return this;
    }

    /**
     * Fails unless the status is 2xx.
     *
     * @return this response
     */
    public SmokeResponse<T> assertOk() {
        if (status < 200 || status >= 300) {
            throw new AssertionError(this + ": expected a 2xx status");
        }
        return this;
    }

    /** The request, the status and the start of the body, e.g. for assertion messages. */
    @Override
    public String toString() {
        String body = rawBody.length() <= 300 ? rawBody : rawBody.substring(0, 297) + "...";
        return request + " → " + status + (body.isEmpty() ? "" : ": " + body);
    }
}
