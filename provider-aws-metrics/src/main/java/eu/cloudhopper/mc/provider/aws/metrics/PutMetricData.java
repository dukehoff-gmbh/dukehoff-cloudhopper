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

import eu.cloudhopper.mc.runtime.spi.WindowStatistics;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The body of a CloudWatch {@code PutMetricData} request (query protocol) for statistics windows:
 * namespace {@value #NAMESPACE}, one dimension {@code Function=<project>/<function id>}.
 * <ul>
 *   <li>{@code Invocations} (Count) and {@code HandlerTime} (Milliseconds) of the window</li>
 *   <li>{@code CpuTime} (Milliseconds), the CPU time of the process during the invocations, where known</li>
 *   <li>{@code MemoryPeak} (Megabytes), the peak resident memory of the instance, where known</li>
 *   <li>{@code ColdStarts} (Count), only for windows with a cold start</li>
 * </ul>
 */
final class PutMetricData {

    static final String NAMESPACE = "Cloudhopper";
    /** CloudWatch accepts at most 1000 values per request; a window has at most 5. */
    static final int MAX_WINDOWS = 200;

    private PutMetricData() {
    }

    /** @return the form-encoded body for at most {@link #MAX_WINDOWS} windows */
    static String body(List<WindowStatistics> windows) {
        if (windows.size() > MAX_WINDOWS) {
            throw new IllegalArgumentException("At most " + MAX_WINDOWS + " windows per request");
        }
        List<String> fields = new ArrayList<>();
        fields.add("Action=PutMetricData");
        fields.add("Version=2010-08-01");
        fields.add("Namespace=" + NAMESPACE);
        int n = 0;
        for (WindowStatistics w : windows) {
            String function = w.project() + "/" + w.functionId();
            String timestamp = Instant.ofEpochMilli(w.endMillis()).toString();
            n = add(fields, n, "Invocations", w.invocations(), "Count", function, timestamp);
            n = add(fields, n, "HandlerTime", w.handlerMillis(), "Milliseconds", function, timestamp);
            if (w.cpuMillis() >= 0) {
                n = add(fields, n, "CpuTime", w.cpuMillis(), "Milliseconds", function, timestamp);
            }
            if (w.memoryPeakMb() >= 0) {
                n = add(fields, n, "MemoryPeak", w.memoryPeakMb(), "Megabytes", function, timestamp);
            }
            if (w.coldStarts() > 0) {
                n = add(fields, n, "ColdStarts", w.coldStarts(), "Count", function, timestamp);
            }
        }
        return String.join("&", fields);
    }

    private static int add(List<String> fields, int n, String name, long value, String unit, String function,
            String timestamp) {
        String member = "MetricData.member." + (n + 1) + ".";
        fields.add(member + "MetricName=" + name);
        fields.add(member + "Value=" + value);
        fields.add(member + "Unit=" + unit);
        fields.add(member + "Timestamp=" + encode(timestamp));
        fields.add(member + "Dimensions.member.1.Name=Function");
        fields.add(member + "Dimensions.member.1.Value=" + encode(function));
        return n + 1;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
