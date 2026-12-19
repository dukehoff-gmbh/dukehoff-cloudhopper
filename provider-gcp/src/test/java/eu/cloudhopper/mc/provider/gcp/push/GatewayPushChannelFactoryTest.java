package eu.cloudhopper.mc.provider.gcp.push;

/*-
 * #%L
 * provider-gcp - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The first connection of a new function instance can time out: only a failed connect is repeated. */
class GatewayPushChannelFactoryTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    @Test
    void connectsAgainUntilTheGatewayAccepts() throws Exception {
        int port = freePort();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<HttpServer> server = new AtomicReference<>();
        Thread later = new Thread(() -> {
            try {
                Thread.sleep(150);
                server.set(gateway(port, 200, calls));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        later.start();
        try {
            channel(port).send("room-1", 1, "hi");
            assertEquals(1, calls.get());
        } finally {
            later.join();
            if (server.get() != null) {
                server.get().stop(0);
            }
        }
    }

    @Test
    void givesUpAfterTheLastConnectAttempt() throws IOException {
        long start = System.nanoTime();
        assertThrows(PushException.class, () -> channel(freePort()).send("room-1", 1, "hi"));
        // waits 100 and 200 ms between the three attempts
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() >= 300);
    }

    @Test
    void doesNotRepeatAnAnswer() throws IOException {
        int port = freePort();
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = gateway(port, 500, calls);
        try {
            assertThrows(PushException.class, () -> channel(port).send("room-1", 1, "hi"));
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    private static PushChannel<String> channel(int port) {
        return new GatewayPushChannelFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(),
                Clock.systemUTC(), new GatewayPushChannelFactory.Settings("http://localhost:" + port, KEY),
                Duration.ofMillis(100)).channel("chat");
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static HttpServer gateway(int port, int status, AtomicInteger calls) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        server.createContext(GatewayPushChannelFactory.MESSAGE_PATH, exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        return server;
    }
}
