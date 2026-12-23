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
import eu.cloudhopper.mc.provider.aws.auth.AwsCredentials;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import javax.net.ssl.SSLSession;

/** Records the calls and answers them with a function of the call. */
class FakeAwsApi extends AwsApi {

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** A recorded call. */
    record Call(URI uri, String service, Map<String, String> headers, String body) {

        String target() {
            return headers.getOrDefault("X-Amz-Target", "").replace("DynamoDB_20120810.", "");
        }

        JsonNode json() {
            try {
                return MAPPER.readTree(body);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** An answer. */
    record Answer(int status, String body) {
    }

    final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    private final Function<Call, Answer> answers;

    FakeAwsApi(Clock clock, Function<Call, Answer> answers) {
        super(HttpClient.newHttpClient(), "eu-central-1", () -> new AwsCredentials("AKID", "secret", null), clock);
        this.answers = answers;
    }

    List<Call> calls(String service) {
        synchronized (calls) {
            return calls.stream().filter(c -> c.service().equals(service)).toList();
        }
    }

    @Override
    HttpResponse<String> post(URI uri, String service, Map<String, String> headers, byte[] body) {
        Call call = new Call(uri, service, headers, new String(body, StandardCharsets.UTF_8));
        calls.add(call);
        Answer answer = answers.apply(call);
        return new Response(uri, answer.status(), answer.body());
    }

    private record Response(URI uri, int statusCode, String body) implements HttpResponse<String> {

        @Override
        public HttpRequest request() {
            return HttpRequest.newBuilder(uri).build();
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (a, b) -> true);
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
