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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import eu.cloudhopper.mc.provider.aws.auth.AwsCredentials;
import eu.cloudhopper.mc.runtime.spi.WindowStatistics;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CloudWatchMetricsTest {

    private static final long NOW = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli();

    private final List<String> sent = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong(NOW);

    private static WindowStatistics window(String function, int cold, long cpu, long rss) {
        return new WindowStatistics("com.example.shop", function, NOW, 60, 40, 8000, cpu, 0, cold, cold > 0 ? 850 : -1, rss, 1);
    }

    private CloudWatchMetrics metrics(String setting, String until, boolean afterResponse) {
        return new CloudWatchMetrics(setting, until, afterResponse, sent::add, clock::get);
    }

    private static Map<String, String> form(String body) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String field : body.split("&")) {
            int eq = field.indexOf('=');
            fields.put(field.substring(0, eq), URLDecoder.decode(field.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return fields;
    }

    @Test
    void aWindowBecomesTheValuesOfOneFunction() {
        Map<String, String> body = form(PutMetricData.body(List.of(window("pricelist", 1, 2400, 180))));
        assertEquals("PutMetricData", body.get("Action"));
        assertEquals("Cloudhopper", body.get("Namespace"));
        List<String> names = new ArrayList<>();
        for (int i = 1; body.containsKey("MetricData.member." + i + ".MetricName"); i++) {
            String m = "MetricData.member." + i + ".";
            names.add(body.get(m + "MetricName") + "=" + body.get(m + "Value") + " " + body.get(m + "Unit"));
            assertEquals("Function", body.get(m + "Dimensions.member.1.Name"));
            assertEquals("com.example.shop/pricelist", body.get(m + "Dimensions.member.1.Value"));
            assertEquals("2026-12-02T10:00:00Z", body.get(m + "Timestamp"));
        }
        assertEquals(List.of("Invocations=40 Count", "HandlerTime=8000 Milliseconds", "CpuTime=2400 Milliseconds",
                "MemoryPeak=180 Megabytes", "ColdStarts=1 Count"), names);
    }

    @Test
    void unknownValuesAndWarmWindowsSendLess() {
        Map<String, String> body = form(PutMetricData.body(List.of(window("pricelist", 0, -1, -1))));
        assertEquals("HandlerTime", body.get("MetricData.member.2.MetricName"));
        assertTrue(!body.containsKey("MetricData.member.3.MetricName"), body.toString());
    }

    @Test
    void theJvmSendsWithTheInvocationThatEndsTheWindow() {
        CloudWatchMetrics metrics = metrics("cloudwatch", null, false);
        metrics.finished("pricelist", 1);
        assertTrue(sent.isEmpty(), "nothing without a window");
        metrics.window(window("pricelist", 1, 120, 180));
        metrics.finished("pricelist", 1);
        assertEquals(1, sent.size());
        metrics.idle();
        assertEquals(1, sent.size());
    }

    @Test
    void theNativeRuntimeSendsAfterTheResponse() {
        CloudWatchMetrics metrics = metrics("cloudwatch", null, true);
        metrics.window(window("pricelist", 1, 120, 180));
        metrics.finished("pricelist", 1);
        assertTrue(sent.isEmpty(), "not before the response");
        metrics.idle();
        assertEquals(1, sent.size());
    }

    @Test
    void nothingIsSentWithoutTheSettingOrAfterTheEnd() {
        for (String setting : new String[] {null, "", "off", "prometheus"}) {
            CloudWatchMetrics metrics = metrics(setting, null, false);
            metrics.window(window("pricelist", 1, 120, 180));
            metrics.finished("pricelist", 1);
        }
        CloudWatchMetrics invalidEnd = metrics("cloudwatch", "next week", false);
        invalidEnd.window(window("pricelist", 1, 120, 180));
        invalidEnd.finished("pricelist", 1);
        assertTrue(sent.isEmpty());

        CloudWatchMetrics limited = metrics("CloudWatch", "2026-12-02T10:05Z", false);
        limited.window(window("pricelist", 1, 120, 180));
        limited.finished("pricelist", 1);
        assertEquals(1, sent.size());
        clock.set(Instant.parse("2026-12-02T10:05:00Z").toEpochMilli());
        limited.window(window("pricelist", 0, 120, 180));
        limited.finished("pricelist", 1);
        assertEquals(1, sent.size(), "nothing after the end");
    }

    @Test
    void aFailureNeverReachesTheFunction() {
        CloudWatchMetrics metrics = new CloudWatchMetrics("cloudwatch", null, false, body -> {
            throw new IOException("unreachable");
        }, clock::get);
        metrics.window(window("pricelist", 1, 120, 180));
        metrics.finished("pricelist", 1);
        metrics.window(window("pricelist", 0, 120, 180));
        metrics.finished("pricelist", 1);
    }

    @Test
    void theClientSignsTheRequestAndReportsErrors() throws Exception {
        List<Map<String, String>> requests = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> request = form(body);
            request.put("authorization", exchange.getRequestHeaders().getFirst("Authorization"));
            request.put("content-type", exchange.getRequestHeaders().getFirst("Content-Type"));
            requests.add(request);
            boolean denied = requests.size() > 1;
            byte[] answer = (denied
                    ? "<ErrorResponse><Error><Code>AccessDenied</Code><Message>not allowed</Message></Error></ErrorResponse>"
                    : "<PutMetricDataResponse/>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(denied ? 403 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            CloudWatchClient client = new CloudWatchClient(HttpClient.newHttpClient(),
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"), "eu-central-1",
                    () -> new AwsCredentials("AKIDEXAMPLE", "secret", "token"),
                    Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
            client.send(PutMetricData.body(List.of(window("pricelist", 0, 120, 180))));
            Map<String, String> request = requests.get(0);
            assertTrue(request.get("authorization").startsWith(
                    "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261202/eu-central-1/monitoring/aws4_request"),
                    request.get("authorization"));
            assertTrue(request.get("content-type").startsWith("application/x-www-form-urlencoded"));
            assertEquals("Invocations", request.get("MetricData.member.1.MetricName"));

            IOException denied = org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                    () -> client.send(PutMetricData.body(List.of(window("pricelist", 0, 120, 180)))));
            assertEquals("CloudWatch PutMetricData: 403 AccessDenied: not allowed", denied.getMessage());
        } finally {
            server.stop(0);
        }
    }
}
