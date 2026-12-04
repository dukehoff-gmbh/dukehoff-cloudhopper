package eu.cloudhopper.mc.provider.azure.auth;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tokens of the function app's managed identity, from the identity endpoint of App Service
 * ({@code IDENTITY_ENDPOINT}, {@code IDENTITY_HEADER}), without the Azure SDK. A token is kept
 * per resource until five minutes before it expires.
 */
public final class ManagedIdentity {

    /** The resource of Blob, Queue and Table Storage. */
    public static final String STORAGE = "https://storage.azure.com/";
    private static final Duration EARLY = Duration.ofMinutes(5);

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final HttpClient http;
    private final URI endpoint;
    private final String header;
    private final Clock clock;

    private record Token(String value, Instant expires) {
    }

    /**
     * @param http     the HTTP client
     * @param endpoint the managed identity endpoint
     * @param header   the secret header value of the identity endpoint
     * @param clock    the clock the expiry is compared with
     */
    public ManagedIdentity(HttpClient http, URI endpoint, String header, Clock clock) {
        this.http = http;
        this.endpoint = endpoint;
        this.header = header;
        this.clock = clock;
    }

    private static ManagedIdentity environment;

    /**
     * @return the identity of the function app, one instance per process so that its tokens are shared
     * @throws IllegalStateException if the app has no managed identity
     */
    public static synchronized ManagedIdentity fromEnvironment() {
        if (environment != null) {
            return environment;
        }
        String endpoint = System.getenv("IDENTITY_ENDPOINT");
        String header = System.getenv("IDENTITY_HEADER");
        if (endpoint == null || header == null) {
            throw new IllegalStateException("No managed identity: IDENTITY_ENDPOINT and IDENTITY_HEADER are not set; "
                    + "the function app needs a system-assigned identity");
        }
        environment = new ManagedIdentity(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                URI.create(endpoint), header, Clock.systemUTC());
        return environment;
    }

    /**
     * @param resource the resource the token is for, e.g. {@link #STORAGE}
     * @return an access token for it
     * @throws IOException if the identity endpoint does not answer with a token
     */
    public String token(String resource) throws IOException, InterruptedException {
        Token token = tokens.get(resource);
        if (token == null || !clock.instant().isBefore(token.expires().minus(EARLY))) {
            token = fetch(resource);
            tokens.put(resource, token);
        }
        return token.value();
    }

    private Token fetch(String resource) throws IOException, InterruptedException {
        URI uri = URI.create(endpoint + (endpoint.toString().contains("?") ? "&" : "?")
                + "resource=" + URLEncoder.encode(resource, StandardCharsets.UTF_8) + "&api-version=2019-08-01");
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("X-IDENTITY-HEADER", header).GET().build(), HttpResponse.BodyHandlers.ofString());
        JsonNode json;
        try {
            json = mapper.readTree(response.body() == null || response.body().isEmpty() ? "{}" : response.body());
        } catch (IOException e) {
            json = mapper.createObjectNode();
        }
        if (response.statusCode() != 200 || !json.hasNonNull("access_token")) {
            throw new IOException("The managed identity endpoint answered " + response.statusCode());
        }
        // expires_on: seconds since the epoch, as a string or a number
        long expiresOn = json.path("expires_on").asLong(0);
        Instant expires = expiresOn > 0 ? Instant.ofEpochSecond(expiresOn) : clock.instant().plus(EARLY);
        return new Token(json.get("access_token").asText(), expires);
    }
}
