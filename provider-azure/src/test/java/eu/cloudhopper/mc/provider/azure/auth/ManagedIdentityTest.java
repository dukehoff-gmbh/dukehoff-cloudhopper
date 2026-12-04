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
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tokens of the managed identity, and the storage account the function app's settings name. */
public class ManagedIdentityTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

    private HttpServer server;
    private final AtomicInteger fetched = new AtomicInteger();
    private volatile String lastQuery;

    @BeforeEach
    public void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/msi/token", exchange -> {
            lastQuery = exchange.getRequestURI().getQuery();
            int n = fetched.incrementAndGet();
            byte[] body = ("{\"access_token\":\"tok" + n + "\",\"expires_on\":\""
                    + NOW.plusSeconds(3600).getEpochSecond() + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders("hdr".equals(exchange.getRequestHeaders().getFirst("X-IDENTITY-HEADER")) ? 200 : 401,
                    body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    public void stop() {
        server.stop(0);
    }

    private ManagedIdentity identity(Instant now) {
        return new ManagedIdentity(HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/msi/token"), "hdr",
                Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    public void keepsATokenUntilShortlyBeforeItExpires() throws Exception {
        ManagedIdentity identity = identity(NOW);
        assertEquals("tok1", identity.token(ManagedIdentity.STORAGE));
        assertEquals("tok1", identity.token(ManagedIdentity.STORAGE));
        assertEquals("resource=https://storage.azure.com/&api-version=2019-08-01", lastQuery);
        assertEquals(1, fetched.get());

        ManagedIdentity later = identity(NOW.plusSeconds(3600 - 60));
        later.token(ManagedIdentity.STORAGE);
        later.token(ManagedIdentity.STORAGE);
        assertEquals(3, fetched.get(), "a token that expires within five minutes is fetched again");
    }

    @Test
    public void authorizesStorageRequestsWithTheToken() throws Exception {
        StorageAccount account = new StorageAccount("acct", null, "https", "core.windows.net", identity(NOW));
        assertEquals("Bearer tok1", account.authorization("GET", "/c/b", Map.of(), 0, "", Map.of()));
        assertEquals("Bearer tok1", account.tableAuthorization("GET", "", "date", "/t"));
        assertTrue(account.awaitRole(System.nanoTime()), "a refusal may be a role that is not effective yet");
        assertTrue(!account.awaitRole(System.nanoTime() - java.time.Duration.ofMinutes(3).toNanos()));
        assertTrue(!new StorageAccount("acct", "a2V5", "https", "core.windows.net").awaitRole(System.nanoTime()),
                "with an account key, a refusal is final");
    }

    @Test
    public void usesTheConnectionStringWithoutAnAccountName() {
        String azurite = "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=a2V5;"
                + "TableEndpoint=http://127.0.0.1:10002/devstoreaccount1";
        Map<String, String> settings = Map.of("AzureWebJobsStorage", azurite);
        assertEquals("devstoreaccount1", StorageAccount.configured(settings::get).name());
        assertEquals(azurite, StorageAccount.connectionString(settings::get));

        Map<String, String> both = Map.of("AzureWebJobsStorage", azurite,
                StorageAccount.CONNECTION, "AccountName=data;AccountKey=a2V5");
        assertEquals("data", StorageAccount.configured(both::get).name());

        assertNull(StorageAccount.connectionString(Map.<String, String>of()::get));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> StorageAccount.configured(Map.<String, String>of()::get));
        assertTrue(e.getMessage().contains("CloudhopperStorage__accountName"), e.getMessage());
    }
}
