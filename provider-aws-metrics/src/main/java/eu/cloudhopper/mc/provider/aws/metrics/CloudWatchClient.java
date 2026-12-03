package eu.cloudhopper.mc.provider.aws.metrics;

/*-
 * #%L
 * provider-aws-metrics - a library from the "Cloudhopper" project.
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sends {@code PutMetricData} requests to CloudWatch, signed with SigV4; one attempt, short timeouts. */
class CloudWatchClient {

    private static final Pattern ERROR_CODE = Pattern.compile("<Code>([^<]*)</Code>");
    private static final Pattern ERROR_MESSAGE = Pattern.compile("<Message>([^<]*)</Message>");

    private final HttpClient http;
    private final URI endpoint;
    private final String region;
    private final Supplier<AwsCredentials> credentials;
    private final Clock clock;

    CloudWatchClient(HttpClient http, URI endpoint, String region, Supplier<AwsCredentials> credentials, Clock clock) {
        this.http = http;
        this.endpoint = endpoint;
        this.region = region;
        this.credentials = credentials;
        this.clock = clock;
    }

    /** The client of the region of the function ({@code AWS_REGION}). */
    static CloudWatchClient forRegion(String region) {
        String suffix = region.startsWith("cn-") ? "amazonaws.com.cn" : "amazonaws.com";
        return new CloudWatchClient(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(),
                URI.create("https://monitoring." + region + "." + suffix + "/"), region,
                AwsCredentials::fromEnvironment, Clock.systemUTC());
    }

    /** @throws IOException if CloudWatch cannot be reached or rejects the request */
    void send(String formBody) throws IOException {
        byte[] body = formBody.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        Map<String, String> signed = SigV4Signer.sign("POST", endpoint, headers, body, "monitoring", region,
                credentials.get(), clock.instant());
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(3))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(builder::header);
        signed.forEach((name, value) -> {
            if (!"Host".equals(name)) {
                builder.header(name, value);
            }
        });
        HttpResponse<String> response;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("CloudWatch PutMetricData: " + response.statusCode() + " "
                    + first(ERROR_CODE, response.body()) + ": " + first(ERROR_MESSAGE, response.body()));
        }
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1) : "";
    }
}
