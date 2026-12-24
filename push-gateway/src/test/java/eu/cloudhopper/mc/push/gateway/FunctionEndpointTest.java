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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Calls that a starting function refuses are repeated, others are not. */
class FunctionEndpointTest {

    private final Deque<Integer> answers = new ConcurrentLinkedDeque<>();
    private final List<String> ids = new ArrayList<>();
    private final HttpServer function = function();

    @AfterEach
    void stop() {
        function.stop(0);
    }

    @Test
    void theTokenIsForTheService() {
        assertEquals("https://app-1.europe-west1.run.app",
                FunctionEndpoint.audience("https://app-1.europe-west1.run.app/events/presence"));
        assertEquals("https://f-1.europe-west1.run.app", FunctionEndpoint.audience("https://f-1.europe-west1.run.app"));
    }

    @Test
    void repeatsWhileTheFunctionStarts() throws IOException {
        answers.addAll(List.of(429, 503, 204));
        endpoint().deliver("{}", Map.of("ce-id", "e1"), 1);
        assertEquals(List.of("e1", "e1", "e1"), ids);
    }

    @Test
    void doesNotRepeatARefusal() {
        answers.addAll(List.of(403, 204));
        IOException failure = assertThrows(IOException.class, () -> endpoint().deliver("{}", Map.of("ce-id", "e2"), 1));
        assertEquals(1, ids.size(), failure.getMessage());
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        for (int i = 0; i < FunctionEndpoint.ATTEMPTS + 1; i++) {
            answers.add(503);
        }
        assertThrows(IOException.class, () -> endpoint().deliver("{}", Map.of("ce-id", "e3"), 1));
        assertEquals(FunctionEndpoint.ATTEMPTS, ids.size());
    }

    private FunctionEndpoint endpoint() {
        return new FunctionEndpoint("chat", List.of("http://localhost:" + function.getAddress().getPort() + "/f"),
                audience -> "token", Duration.ofMillis(10));
    }

    private HttpServer function() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/f", exchange -> {
                exchange.getRequestBody().readAllBytes();
                synchronized (ids) {
                    ids.add(exchange.getRequestHeaders().getFirst("ce-id"));
                }
                Integer status = answers.poll();
                exchange.sendResponseHeaders(status == null ? 204 : status, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
