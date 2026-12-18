package eu.cloudhopper.mc.push.gateway;

/*-
 * #%L
 * push-gateway - a library from the "Cloudhopper" project.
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

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ID tokens of the service account the gateway runs as, from the metadata server of Cloud Run.
 * A token is valid for an hour; it is used for 50 minutes.
 */
public class MetadataIdTokens implements IdTokens {

    private static final String URL =
            "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity?audience=";
    private static final Duration REUSE = Duration.ofMinutes(50);

    private record Cached(String token, Instant until) {
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Override
    public String token(String audience) throws IOException {
        Cached cached = cache.get(audience);
        if (cached != null && Instant.now().isBefore(cached.until())) {
            return cached.token();
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(URL + URLEncoder.encode(audience, StandardCharsets.UTF_8)))
                .header("Metadata-Flavor", "Google").timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while asking the metadata server for an ID token", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("The metadata server answered " + response.statusCode() + " for an ID token");
        }
        String token = response.body().trim();
        cache.put(audience, new Cached(token, Instant.now().plus(REUSE)));
        return token;
    }
}
