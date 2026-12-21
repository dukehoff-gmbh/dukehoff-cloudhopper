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

import eu.cloudhopper.mc.provider.aws.auth.AwsCredentials;
import eu.cloudhopper.mc.provider.aws.auth.SigV4Signer;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Signed calls to the AWS APIs push needs (DynamoDB, the API Gateway Management API, Lambda),
 * without the AWS SDK.
 */
class AwsApi {

    private final HttpClient http;
    private final String region;
    private final Supplier<AwsCredentials> credentials;
    private final Clock clock;

    AwsApi(HttpClient http, String region, Supplier<AwsCredentials> credentials, Clock clock) {
        this.http = http;
        this.region = region;
        this.credentials = credentials;
        this.clock = clock;
    }

    /** The region of the calls. */
    String region() {
        return region;
    }

    /**
     * Sends a POST request signed for the service.
     *
     * @param uri     the URI, its path segments encoded with {@link #encode}
     * @param service the signing name, e.g. {@code dynamodb}
     * @param headers the headers to send and sign
     * @param body    the body
     * @return the response
     */
    HttpResponse<String> post(URI uri, String service, Map<String, String> headers, byte[] body)
            throws IOException, InterruptedException {
        Map<String, String> signed = SigV4Signer.sign("POST", uri, headers, body, service, region, credentials.get(),
                clock.instant());
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(builder::header);
        signed.forEach((name, value) -> {
            if (!"Host".equals(name)) {
                builder.header(name, value);
            }
        });
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** A path segment encoded as RFC 3986 requires, e.g. a connection ID or a function ARN. */
    static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A")
                .replace("%7E", "~");
    }
}
