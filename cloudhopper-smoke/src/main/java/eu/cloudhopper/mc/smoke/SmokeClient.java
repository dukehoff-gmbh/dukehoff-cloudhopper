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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The base of the client that the annotation processor generates for the functions of a project
 * ({@code target/generated-test-sources/cloudhopper}): one method per function, with the
 * function's path, query and header parameters, its body and its result type. Use it in tests
 * annotated with {@link CloudhopperSmokeTest}, which pass the client as a parameter:
 * <pre>{@code
 * @CloudhopperSmokeTest
 * class OrderSmokeIT {
 *     @Test
 *     void createAndRead(ShopClient client) {
 *         Order created = client.createOrder(new OrderRequest("book")).assertStatus(201).body();
 *         assertEquals("book", client.getOrder(created.id()).assertOk().body().item());
 *     }
 * }
 * }</pre>
 * <p>The base URL comes from the system property {@code cloudhopper.smoke.url} or the environment
 * variable {@code CLOUDHOPPER_SMOKE_URL}. Where functions have URLs of their own (a Cloud Run
 * service or function app per function, a Knative service per identity),
 * {@code cloudhopper.smoke.url.<function ID>} ({@code CLOUDHOPPER_SMOKE_URL_<FUNCTION_ID>}) sets
 * the base URL of one function. Bodies are sent and read as JSON, as the functions do; a
 * {@code String} body is sent as it is. Every call is recorded for the smoke test report.</p>
 */
public abstract class SmokeClient {

    /** The targets that serve the endpoints of schedules, events and direct invocations over HTTP. */
    private static final Set<String> DIRECT_ENDPOINTS = Set.of("springboot-http", "knative", "scaleway-terraform");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}/]+)}");

    /** The base URLs that answered once; the first call to a URL waits for the application to start. */
    private static final Set<String> STARTED = ConcurrentHashMap.newKeySet();

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final SmokeSettings settings;
    private final HttpClient http;
    private final Map<String, String> defaultHeaders = new LinkedHashMap<>();

    /** A client for the base URL of the settings ({@code cloudhopper.smoke.url}). */
    protected SmokeClient() {
        this(SmokeSettings.fromEnvironment());
    }

    /** A client for the given base URL, e.g. {@code http://localhost:8080}. */
    protected SmokeClient(String baseUrl) {
        this(SmokeSettings.fromEnvironment().withUrl(baseUrl));
    }

    private SmokeClient(SmokeSettings settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** The base URL of the application. */
    public final String baseUrl() {
        return settings.url();
    }

    /**
     * Sends a header with every request of this client, e.g. {@code Authorization} for functions
     * that require a token.
     *
     * @return this client
     */
    public final SmokeClient defaultHeader(String name, String value) {
        if (value == null) {
            defaultHeaders.remove(name);
        } else {
            defaultHeaders.put(name, value);
        }
        return this;
    }

    /** The JSON mapper for bodies and results; register modules of your own on it. */
    public final ObjectMapper objectMapper() {
        return mapper;
    }

    /**
     * Fails for schedules, events and functions without a trigger on a target that has no HTTP
     * endpoint for them (the cloud targets call them through their own services).
     *
     * @param target the target the client was generated for
     * @param what   what the call needs, for the message
     */
    protected static void requireDirectEndpoints(String target, String what) {
        if (!DIRECT_ENDPOINTS.contains(target)) {
            throw new UnsupportedOperationException(what + " has no HTTP endpoint on " + target
                    + "; it is reachable on springboot-http, knative and scaleway-terraform");
        }
    }

    /**
     * Calls a function.
     *
     * @param functionId the function ID, for the report
     * @param method     the HTTP method
     * @param path       the path, with placeholders such as {@code {id}}
     * @param pathParams the values of the placeholders
     * @param query      the query parameters; {@code null} and empty {@link Optional} values are left out
     * @param headers    the header parameters; {@code null} values are left out
     * @param hasBody    whether the function takes a body
     * @param body       the body
     * @param resultType the type of the result
     */
    protected final <T> SmokeResponse<T> call(String functionId, String method, String path, Map<String, Object> pathParams,
            Map<String, Object> query, Map<String, Object> headers, boolean hasBody, Object body,
            TypeReference<T> resultType) {
        String resolvedPath = resolve(path, pathParams);
        String request = method + " " + resolvedPath;
        String base = baseUrl(functionId);
        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(URI.create(join(base, resolvedPath) + query(query)))
                    .timeout(settings.timeout());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(request + ": " + e.getMessage(), e);
        }
        String contentType = null;
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        Object value = body instanceof Optional<?> optional ? optional.orElse(null) : body;
        if (hasBody && value != null) {
            if (value instanceof String text) {
                publisher = HttpRequest.BodyPublishers.ofString(text);
                contentType = "text/plain; charset=utf-8";
            } else {
                try {
                    publisher = HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(value));
                } catch (JsonProcessingException e) {
                    throw new IllegalArgumentException(request + ": cannot write the body as JSON: " + e.getMessage(), e);
                }
                contentType = "application/json";
            }
        }
        builder.method(method, publisher);
        Map<String, String> all = new LinkedHashMap<>(defaultHeaders);
        if (contentType != null) {
            all.putIfAbsent("Content-Type", contentType);
        }
        if (headers != null) {
            headers.forEach((name, v) -> {
                Object h = v instanceof Optional<?> o ? o.orElse(null) : v;
                if (h != null) {
                    all.put(name, String.valueOf(h));
                }
            });
        }
        all.forEach(builder::header);
        HttpResponse<String> response = send(builder.build(), request, base);
        SmokeRecorder.record(functionId, request, response.statusCode());
        return new SmokeResponse<>(functionId, request, response.statusCode(), response.headers().map(), response.body(),
                mapper, mapper.getTypeFactory().constructType(resultType));
    }

    /** The base URL of a function: its own one ({@code cloudhopper.smoke.url.<id>}), else the common one. */
    private String baseUrl(String functionId) {
        String own = SmokeSettings.setting("cloudhopper.smoke.url." + functionId);
        return own != null ? own : settings.url();
    }

    private HttpResponse<String> send(HttpRequest request, String description, String base) {
        Instant deadline = STARTED.contains(base) ? Instant.now() : Instant.now().plus(settings.startWait());
        while (true) {
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                STARTED.add(base);
                return response;
            } catch (ConnectException e) {
                if (Instant.now().isAfter(deadline)) {
                    throw new AssertionError(description + ": no connection to " + base, e);
                }
                sleep();
            } catch (IOException e) {
                throw new AssertionError(description + ": no answer from " + base + ": " + e, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(description + ": interrupted", e);
            }
        }
    }

    static String resolve(String path, Map<String, Object> pathParams) {
        Matcher m = PLACEHOLDER.matcher(path);
        StringBuilder resolved = new StringBuilder();
        while (m.find()) {
            Object value = pathParams == null ? null : pathParams.get(m.group(1));
            if (value == null) {
                throw new IllegalArgumentException(path + ": no value for the path parameter " + m.group(1));
            }
            m.appendReplacement(resolved, Matcher.quoteReplacement(encode(String.valueOf(value))));
        }
        m.appendTail(resolved);
        return resolved.toString();
    }

    static String query(Map<String, Object> query) {
        StringJoiner joiner = new StringJoiner("&", "?", "");
        joiner.setEmptyValue("");
        if (query != null) {
            query.forEach((name, v) -> {
                Object value = v instanceof Optional<?> o ? o.orElse(null) : v;
                if (value instanceof Iterable<?> values) {
                    values.forEach(each -> joiner.add(encode(name) + "=" + encode(String.valueOf(each))));
                } else if (value != null) {
                    joiner.add(encode(name) + "=" + encode(String.valueOf(value)));
                }
            });
        }
        return joiner.toString();
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String join(String baseUrl, String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return base + (path.startsWith("/") ? path : "/" + path);
    }

    private static void sleep() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
