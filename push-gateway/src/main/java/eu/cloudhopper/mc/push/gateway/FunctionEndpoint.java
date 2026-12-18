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

    private final String channel;
    private final List<String> urls;
    private final IdTokens idTokens;

    public FunctionEndpoint(String channel, List<String> urls, IdTokens idTokens) {
        this.channel = channel;
        this.urls = List.copyOf(urls);
        this.idTokens = idTokens;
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
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                        .header("Authorization", "Bearer " + idTokens.token(url))
                        .header("Content-Type", "application/json")
                        .header("ce-specversion", "1.0")
                        .header("ce-type", PUSH_EVENT)
                        .POST(HttpRequest.BodyPublishers.ofString(body));
                headers.forEach(request::header);
                HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 300) {
                    throw new IOException("Function " + url + " answered " + response.statusCode());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while calling " + url, e);
            } catch (IOException e) {
                // the other functions of the channel still get the event
                failure = failure == null ? e : failure;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
