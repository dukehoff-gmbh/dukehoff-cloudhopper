package eu.cloudhopper.mc.test.tck.api;

/*-
 * #%L
 * test-tck-api - a library from the "Cloudhopper" project.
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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public class HttpClientHelper {

    public static HttpResponse get(URI uri) throws Exception {
        return request("GET", uri, null, Map.of());
    }

    public static HttpResponse get(URI uri, Map<String, String> headers) throws Exception {
        return request("GET", uri, null, headers);
    }

    public static HttpResponse post(URI uri, String jsonBody) throws Exception {
        return request("POST", uri, jsonBody, Map.of());
    }

    public static HttpResponse put(URI uri, String jsonBody) throws Exception {
        return request("PUT", uri, jsonBody, Map.of());
    }

    public static HttpResponse delete(URI uri) throws Exception {
        return request("DELETE", uri, null, Map.of());
    }

    public static HttpResponse patch(URI uri, String jsonBody) throws Exception {
        return request("PATCH", uri, jsonBody, Map.of());
    }

    /**
     * A request without body with headers HttpURLConnection refuses to send, e.g. {@code Origin}
     * and {@code Access-Control-Request-Method} of a CORS preflight.
     *
     * @param method  e.g. {@code OPTIONS}
     * @param uri     the URL
     * @param headers the request headers
     * @return the response
     */
    public static HttpResponse send(String method, URI uri, Map<String, String> headers) throws Exception {
        java.net.http.HttpRequest.Builder request = java.net.http.HttpRequest.newBuilder(uri)
                .timeout(java.time.Duration.ofSeconds(30))
                .method(method, java.net.http.HttpRequest.BodyPublishers.noBody());
        headers.forEach(request::header);
        java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(30)).build()
                .send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        Map<String, String> responseHeaders = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        response.headers().map().forEach((name, values) -> {
            if (!values.isEmpty()) {
                responseHeaders.put(name, values.get(0));
            }
        });
        return new HttpResponse(response.statusCode(), response.body(), responseHeaders);
    }

    /**
     * A POST with a body sent byte for byte, e.g. with line breaks, non-ASCII or binary content.
     *
     * @param uri     the URL
     * @param body    the body
     * @param headers the request headers, with {@code Content-Type}
     * @return the response
     */
    public static HttpResponse postBytes(URI uri, byte[] body, Map<String, String> headers) throws Exception {
        java.net.http.HttpRequest.Builder request = java.net.http.HttpRequest.newBuilder(uri)
                .timeout(java.time.Duration.ofSeconds(30))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(request::header);
        java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(30)).build()
                .send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<String, String> responseHeaders = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        response.headers().map().forEach((name, values) -> {
            if (!values.isEmpty()) {
                responseHeaders.put(name, values.get(0));
            }
        });
        return new HttpResponse(response.statusCode(), response.body(), responseHeaders);
    }

    private static HttpResponse request(String method, URI uri, String body, Map<String, String> headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setRequestMethod(method);
        headers.forEach(conn::setRequestProperty);
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(30000);

        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        }

        int responseCode = conn.getResponseCode();
        InputStream responseStream = responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream();

        // an error response may come without a body (e.g. HTTP 500 from GCP API Gateway); the caller checks the status
        String responseBody = responseStream == null ? ""
                : new String(responseStream.readAllBytes(), StandardCharsets.UTF_8);

        Map<String, String> responseHeaders = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        conn.getHeaderFields().forEach((name, values) -> {
            if (name != null && values != null && !values.isEmpty()) {
                responseHeaders.put(name, values.get(0));
            }
        });
        return new HttpResponse(responseCode, responseBody, responseHeaders);
    }

    public static class HttpResponse {
        private final int statusCode;
        private final String body;
        private final Map<String, String> headers;

        public HttpResponse(int statusCode, String body) {
            this(statusCode, body, Map.of());
        }

        public HttpResponse(int statusCode, String body, Map<String, String> headers) {
            this.statusCode = statusCode;
            this.body = body;
            this.headers = headers;
        }

        /**
         * @return the response headers (first value of each), keyed case-insensitively
         */
        public Map<String, String> getHeaders() {
            return headers;
        }

        /**
         * @param name the header name, matched case-insensitively
         * @return the first value of the header, or {@code null}
         */
        public String getHeader(String name) {
            return headers.get(name);
        }

        public int getStatusCode() {
            return statusCode;
        }

        public String getBody() {
            return body;
        }
    }
}