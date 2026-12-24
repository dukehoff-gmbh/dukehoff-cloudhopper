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

import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * The {@code @EventTrigger(source = PUSH)} functions of one channel, for the push hub of
 * provider-springboot: each connect and disconnect goes to every function of the channel as an
 * HTTP POST with the {@link eu.cloudhopper.mc.runtime.PushEvent} as the body, the CloudEvents
 * attributes as {@code ce-} headers and an ID token of the gateway.
 */
public class FunctionEndpoint implements EventEndpoint {

    /** The CloudEvent type the GCP runtime takes as a push event (GcpCloudFunctionRequestHandler.PUSH_EVENT). */
    static final String PUSH_EVENT = "eu.cloudhopper.push.v1.event";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** Calls per function and event: Cloud Run answers 429 or 503 while it starts an instance. */
    static final int ATTEMPTS = 5;

    private final String channel;
    private final List<String> urls;
    private final IdTokens idTokens;
    private final Duration backoff;

    public FunctionEndpoint(String channel, List<String> urls, IdTokens idTokens) {
        this(channel, urls, idTokens, Duration.ofSeconds(1));
    }

    /**
     * @param backoff the wait before the second call; it doubles for each further call
     */
    FunctionEndpoint(String channel, List<String> urls, IdTokens idTokens, Duration backoff) {
        this.channel = channel;
        this.urls = List.copyOf(urls);
        this.idTokens = idTokens;
        this.backoff = backoff;
    }

    @Override
    public String functionId() {
        return "push-" + channel;
    }

    @Override
    public EventSource source() {
        return EventSource.PUSH;
    }

    @Override
    public String name() {
        return channel;
    }

    @Override
    public void deliver(String body, Map<String, String> headers, int deliveryAttempt) throws IOException {
        IOException failure = null;
        for (String url : urls) {
            try {
                call(url, body, headers);
            } catch (IOException e) {
                // the other functions of the channel still get the event
                failure = failure == null ? e : failure;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Calls one function, again after a network error, 429 or 5xx (a function that is starting or
     * scaling), up to {@link #ATTEMPTS} times with the same {@code ce-id}.
     */
    private void call(String url, String body, Map<String, String> headers) throws IOException {
        Duration wait = backoff;
        for (int attempt = 1; ; attempt++) {
            IOException failure = attempt(url, body, headers);
            if (failure == null) {
                return;
            }
            if (attempt >= ATTEMPTS) {
                throw failure;
            }
            pause(url, wait);
            wait = wait.multipliedBy(2);
        }
    }

    /**
     * Calls the function once.
     *
     * @return {@code null} on success, the failure if another call may succeed
     * @throws IOException if another call would fail the same way (4xx other than 429), or on interrupt
     */
    private IOException attempt(String url, String body, Map<String, String> headers) throws IOException {
        int status;
        try {
            status = send(url, body, headers);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            return e;
        }
        if (status < 300) {
            return null;
        }
        IOException failure = new IOException("Function " + url + " answered " + status);
        if (status != 429 && status < 500) {
            throw failure;
        }
        return failure;
    }

    private int send(String url, String body, Map<String, String> headers) throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + idTokens.token(audience(url)))
                .header("Content-Type", "application/json")
                .header("ce-specversion", "1.0")
                .header("ce-type", PUSH_EVENT)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        try {
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while calling " + url);
        }
    }

    /**
     * The audience of the ID token for a function: scheme and host of its URL. Cloud Run accepts
     * the address of the service, and a function on gcp-cloudrun is a path of its service.
     */
    static String audience(String url) {
        URI uri = URI.create(url);
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    private static void pause(String url, Duration wait) throws IOException {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while calling " + url);
        }
    }
}
