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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A storage account and the authorization of requests to it: SharedKey with the account key of
 * a connection string, or a token of the function app's managed identity.
 * <p>
 * The functions' data (buckets, tables, queues) is in the account the function app's settings
 * name: {@code CloudhopperStorage__accountName} with the managed identity, which has roles on
 * exactly the containers, tables and queues of its functions; otherwise the connection string
 * {@code CloudhopperStorage}, or {@code AzureWebJobsStorage} (e.g. Azurite when testing locally).
 *
 * @param name           the account name
 * @param key            the account key (Base64), {@code null} with a managed identity
 * @param protocol       {@code https} or {@code http}
 * @param endpointSuffix e.g. {@code core.windows.net}
 * @param identity       the managed identity, {@code null} with an account key
 */
public record StorageAccount(String name, String key, String protocol, String endpointSuffix, ManagedIdentity identity) {

    private static final java.time.Duration ROLE_DELAY = java.time.Duration.ofMinutes(2);
    private static final java.time.Duration ROLE_POLL = java.time.Duration.ofSeconds(5);

    /** The setting of the functions' storage account (the connection of the queue triggers). */
    public static final String CONNECTION = "CloudhopperStorage";

    /**
     * An account with a key.
     *
     * @param name           the account name
     * @param key            the account key (Base64)
     * @param protocol       {@code https} or {@code http}
     * @param endpointSuffix e.g. {@code core.windows.net}
     */
    public StorageAccount(String name, String key, String protocol, String endpointSuffix) {
        this(name, key, protocol, endpointSuffix, null);
    }

    /**
     * @param settings the function app's settings by name; {@code null} if one is not set
     * @return the functions' storage account (see the class description)
     * @throws IllegalStateException if no account is set
     */
    public static StorageAccount configured(java.util.function.UnaryOperator<String> settings) {
        String accountName = settings.apply(CONNECTION + "__accountName");
        if (accountName != null && !accountName.isBlank()) {
            return new StorageAccount(accountName.trim(), null, "https", "core.windows.net", ManagedIdentity.fromEnvironment());
        }
        String connection = connectionString(settings);
        if (connection == null) {
            throw new IllegalStateException("The function app has no storage account for the functions: none of "
                    + CONNECTION + "__accountName, " + CONNECTION + " and AzureWebJobsStorage is set");
        }
        return parse(connection);
    }

    /**
     * @param settings the function app's settings by name; {@code null} if one is not set
     * @return the connection string of the functions' storage account, {@code null} if the
     *         account is reached with the managed identity or not set
     */
    public static String connectionString(java.util.function.UnaryOperator<String> settings) {
        String connection = settings.apply(CONNECTION);
        if (connection == null || connection.isBlank()) {
            connection = settings.apply("AzureWebJobsStorage");
        }
        return connection == null || connection.isBlank() ? null : connection;
    }

    /**
     * @param connectionString {@code DefaultEndpointsProtocol=https;AccountName=...;AccountKey=...;EndpointSuffix=...}
     * @return the account
     * @throws IllegalArgumentException if the account name or key is missing
     */
    public static StorageAccount parse(String connectionString) {
        Map<String, String> parts = new HashMap<>();
        for (String part : connectionString.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                parts.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }
        String name = parts.get("AccountName");
        String key = parts.get("AccountKey");
        if (name == null || key == null) {
            throw new IllegalArgumentException("The connection string has no AccountName or AccountKey");
        }
        return new StorageAccount(name, key, parts.getOrDefault("DefaultEndpointsProtocol", "https"),
                parts.getOrDefault("EndpointSuffix", "core.windows.net"));
    }

    /**
     * @param service {@code queue}, {@code blob}, …
     * @return the endpoint of a service, e.g. {@code https://acct.queue.core.windows.net}
     */
    public String endpoint(String service) {
        return protocol + "://" + name + "." + service + "." + endpointSuffix;
    }

    /**
     * The {@code Authorization} header of a request, signed with SharedKey (Blob, Queue and File
     * services, version 2009-09-19 and later).
     *
     * @param method        the HTTP method
     * @param path          the URL path, e.g. {@code /orders/messages}
     * @param query         the query parameters, may be empty
     * @param contentLength the body length; 0 signs an empty length
     * @param contentType   the content type, or an empty string
     * @param msHeaders     the {@code x-ms-*} headers that are sent
     * @return the header value {@code SharedKey <account>:<signature>}
     */
    public String sharedKey(String method, String path, Map<String, String> query, long contentLength,
            String contentType, Map<String, String> msHeaders) {
        StringBuilder canonicalHeaders = new StringBuilder();
        new TreeMap<>(lowercase(msHeaders)).forEach((n, v) -> canonicalHeaders.append(n).append(':').append(v.trim()).append('\n'));
        StringBuilder resource = new StringBuilder("/").append(name).append(path);
        new TreeMap<>(lowercase(query)).forEach((n, v) -> resource.append('\n').append(n).append(':').append(v));
        String stringToSign = method + "\n"
                + "\n" // Content-Encoding
                + "\n" // Content-Language
                + (contentLength == 0 ? "" : String.valueOf(contentLength)) + "\n"
                + "\n" // Content-MD5
                + contentType + "\n"
                + "\n" // Date: x-ms-date is used
                + "\n" // If-Modified-Since
                + "\n" // If-Match
                + "\n" // If-None-Match
                + "\n" // If-Unmodified-Since
                + "\n" // Range
                + canonicalHeaders
                + resource;
        return "SharedKey " + name + ":" + sign(stringToSign);
    }

    /**
     * The {@code Authorization} header of a request to the Table service, signed with SharedKey.
     *
     * @param method      the HTTP method
     * @param contentType the content type, or an empty string
     * @param date        the value of the {@code x-ms-date} header
     * @param path        the encoded URL path as sent, e.g. {@code /orders(PartitionKey='a',RowKey='b')}
     * @return the header value {@code SharedKey <account>:<signature>}
     */
    public String tableSharedKey(String method, String contentType, String date, String path) {
        String stringToSign = method + "\n"
                + "\n" // Content-MD5
                + contentType + "\n"
                + date + "\n"
                + "/" + name + path;
        return "SharedKey " + name + ":" + sign(stringToSign);
    }

    /**
     * The {@code Authorization} header of a request to the Blob or Queue service: a token of the
     * managed identity, or SharedKey (see {@link #sharedKey}).
     *
     * @param method        the HTTP method
     * @param path          the URL path
     * @param query         the query parameters, may be empty
     * @param contentLength the body length
     * @param contentType   the content type, or an empty string
     * @param msHeaders     the {@code x-ms-*} headers that are sent
     * @return the header value
     * @throws IOException if the managed identity has no token
     */
    public String authorization(String method, String path, Map<String, String> query, long contentLength,
            String contentType, Map<String, String> msHeaders) throws IOException, InterruptedException {
        return identity != null ? "Bearer " + identity.token(ManagedIdentity.STORAGE)
                : sharedKey(method, path, query, contentLength, contentType, msHeaders);
    }

    /**
     * The {@code Authorization} header of a request to the Table service: a token of the managed
     * identity, or SharedKey (see {@link #tableSharedKey}).
     *
     * @param method      the HTTP method
     * @param contentType the content type, or an empty string
     * @param date        the value of the {@code x-ms-date} header
     * @param path        the encoded URL path as sent
     * @return the header value
     * @throws IOException if the managed identity has no token
     */
    public String tableAuthorization(String method, String contentType, String date, String path)
            throws IOException, InterruptedException {
        return identity != null ? "Bearer " + identity.token(ManagedIdentity.STORAGE)
                : tableSharedKey(method, contentType, date, path);
    }

    /**
     * With a managed identity, a refused request (403) can be a role assignment that has not
     * taken effect yet, which takes up to a few minutes after a deployment. Waits a little before
     * the request is sent again.
     *
     * @param since {@link System#nanoTime()} of the first refusal of the request
     * @return whether to send the request again: with a managed identity, for up to two minutes
     *         after the first refusal
     */
    public boolean awaitRole(long since) throws InterruptedException {
        if (identity == null || System.nanoTime() - since > ROLE_DELAY.toNanos()) {
            return false;
        }
        Thread.sleep(ROLE_POLL.toMillis());
        return true;
    }

    private String sign(String stringToSign) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(key), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> lowercase(Map<String, String> map) {
        Map<String, String> result = new HashMap<>();
        map.forEach((n, v) -> result.put(n.toLowerCase(Locale.ROOT), v));
        return result;
    }

    @Override
    public String toString() {
        return "StorageAccount[" + name + "]";
    }
}
