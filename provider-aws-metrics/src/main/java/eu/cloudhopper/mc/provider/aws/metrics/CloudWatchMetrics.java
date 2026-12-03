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

import eu.cloudhopper.mc.runtime.spi.InvocationObserver;
import eu.cloudhopper.mc.runtime.spi.WindowStatistics;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Sends the statistics windows of a function as CloudWatch metrics ({@link PutMetricData}), when
 * the function's environment turns it on:
 * <ul>
 *   <li>{@code CLOUDHOPPER_METRICS=cloudwatch}</li>
 *   <li>{@code CLOUDHOPPER_METRICS_UNTIL}, optional: an ISO timestamp (e.g. {@code 2026-12-07T00:00Z})
 *       after which nothing is sent any more</li>
 * </ul>
 * On the JVM, the invocation that ends a window sends it (once per window and instance). In the
 * native runtime, the windows are sent after the response, before the next invocation. A failure is
 * logged once and never fails the function; the windows of a failed request are dropped.
 */
public class CloudWatchMetrics implements InvocationObserver {

    /** The windows kept for the next request when sending is delayed. */
    static final int MAX_PENDING = PutMetricData.MAX_WINDOWS;

    interface Sender {
        void send(String body) throws IOException;
    }

    private final boolean enabled;
    private final Instant until;
    private final boolean afterResponse;
    private final Sender sender;
    private final LongSupplier clock;
    private final List<WindowStatistics> pending = new ArrayList<>();
    private boolean failureReported;
    private boolean endReported;

    /** Configured by the environment; used by {@link java.util.ServiceLoader}. */
    public CloudWatchMetrics() {
        this(System.getenv("CLOUDHOPPER_METRICS"), System.getenv("CLOUDHOPPER_METRICS_UNTIL"),
                "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode")),
                lazyClient(), System::currentTimeMillis);
    }

    CloudWatchMetrics(String setting, String until, boolean afterResponse, Sender sender, LongSupplier clock) {
        String mode = setting == null ? "" : setting.trim().toLowerCase(Locale.ROOT);
        boolean on = mode.equals("cloudwatch");
        if (!on && !mode.isEmpty() && !mode.equals("off")) {
            System.err.println("Cloudhopper: CLOUDHOPPER_METRICS=" + setting.trim()
                    + " is not supported by provider-aws-metrics (use cloudwatch or off); no metrics are sent");
        }
        Instant end = null;
        if (on && until != null && !until.isBlank()) {
            try {
                end = OffsetDateTime.parse(until.trim()).toInstant();
            } catch (DateTimeParseException e) {
                System.err.println("Cloudhopper: CLOUDHOPPER_METRICS_UNTIL=" + until.trim()
                        + " is no ISO timestamp such as 2026-12-07T00:00Z; no metrics are sent");
                on = false;
            }
        }
        this.enabled = on;
        this.until = end;
        this.afterResponse = afterResponse;
        this.sender = sender;
        this.clock = clock;
    }

    /** The client is created with the first request, so that a function without metrics never builds one. */
    private static Sender lazyClient() {
        return new Sender() {
            private CloudWatchClient client;

            @Override
            public void send(String body) throws IOException {
                if (client == null) {
                    String region = System.getenv("AWS_REGION");
                    if (region == null || region.isBlank()) {
                        throw new IOException("AWS_REGION is not set");
                    }
                    client = CloudWatchClient.forRegion(region.trim());
                }
                client.send(body);
            }
        };
    }

    @Override
    public void started(String functionId, boolean coldStart) {
    }

    @Override
    public synchronized void window(WindowStatistics statistics) {
        if (!active()) {
            return;
        }
        if (pending.size() >= MAX_PENDING) {
            pending.remove(0);
        }
        pending.add(statistics);
    }

    @Override
    public void finished(String functionId, long durationNanos) {
        if (!afterResponse) {
            flush();
        }
    }

    @Override
    public void idle() {
        flush();
    }

    @Override
    public synchronized void restored() {
        // windows of the priming before the snapshot are not those of this instance
        pending.clear();
    }

    /** Sends the pending windows. */
    synchronized void flush() {
        if (pending.isEmpty()) {
            return;
        }
        List<WindowStatistics> windows = List.copyOf(pending);
        pending.clear();
        if (!active()) {
            return;
        }
        try {
            sender.send(PutMetricData.body(windows));
        } catch (IOException | RuntimeException e) {
            if (!failureReported) {
                failureReported = true;
                System.err.println("Cloudhopper: cannot send the metrics to CloudWatch (reported once): " + e.getMessage());
            }
        }
    }

    private boolean active() {
        if (!enabled) {
            return false;
        }
        if (until != null && clock.getAsLong() >= until.toEpochMilli()) {
            if (!endReported) {
                endReported = true;
                System.out.println("Cloudhopper: CLOUDHOPPER_METRICS_UNTIL=" + until + " has passed; no more metrics are sent");
            }
            return false;
        }
        return true;
    }
}
