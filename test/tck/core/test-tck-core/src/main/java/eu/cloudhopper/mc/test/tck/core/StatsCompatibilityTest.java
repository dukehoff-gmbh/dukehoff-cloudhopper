package eu.cloudhopper.mc.test.tck.core;

/*-
 * #%L
 * test-tck-core - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest;
import eu.cloudhopper.mc.test.tck.api.FeatureAwareTest;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Assert;

/**
 * The statistics line (CLOUDHOPPER-STATS) of the instances: a function that computes reports
 * its CPU time, a function that waits reports its wall-clock time but little CPU, and an
 * instance reports its cold start.
 * <p>
 * The first window of an instance ends after its first invocation, later windows after 60 s.
 * {@code cpu} counts only the CPU time during invocations, {@code idle} the CPU time between them
 * (JIT, GC), which exists where the platform does not freeze an instance between requests.
 * Several functions in one instance (Azure, Knative, Scaleway, Spring Boot) share its CPU time
 * ({@code fns} &gt; 1); there the CPU values depend on the other tests and are not checked.
 */
public class StatsCompatibilityTest implements FeatureAwareTest {

    private static final String COMPUTE = "statscpu";
    private static final String WAIT = "statswait";
    /** The CPU time of the computing function (StatsFunctions.CPU_MILLIS), minus the 10 ms resolution. */
    private static final long MIN_CPU = 250;
    private static final long WAIT_MILLIS = 1000;
    private static final int MAX_ATTEMPTS = 10;

    @Override
    public void run(TestContext context) throws Exception {
        // only the lines of this run: a log store may keep those of an earlier run of the same functions
        java.time.Instant since = java.time.Instant.now().minusSeconds(60);
        context.invokeFunctionDirect(COMPUTE, null);
        context.invokeFunctionDirect(WAIT, null);
        // the next invocations end the 60 s window of instances that had invocations before
        System.out.println("📊 Waiting 61s for the statistics window to end...");
        Thread.sleep(61_000);
        context.invokeFunctionDirect(COMPUTE, null);
        context.invokeFunctionDirect(WAIT, null);

        List<Map<String, String>> compute = List.of();
        List<Map<String, String>> waiting = List.of();
        List<Map<String, String>> all = List.of();
        // logs reach the platform's log store with a delay (minutes on Azure Application Insights)
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            List<String> logs = context.fetchLogs(COMPUTE, since);
            all = stats(logs, "");
            compute = stats(logs, COMPUTE);
            waiting = stats(context.fetchLogs(WAIT, since), WAIT);
            // the cold start's line can arrive later than the others (Application Insights)
            if (!compute.isEmpty() && !waiting.isEmpty() && all.stream().anyMatch(line -> number(line, "cold") >= 1)) {
                break;
            }
            System.out.println("📊 No statistics lines yet (attempt " + attempt + ")");
            Thread.sleep(30_000);
        }
        System.out.println("📊 " + COMPUTE + ": " + compute);
        System.out.println("📊 " + WAIT + ": " + waiting);
        Assert.assertFalse("a CLOUDHOPPER-STATS line of " + COMPUTE, compute.isEmpty());
        Assert.assertFalse("a CLOUDHOPPER-STATS line of " + WAIT, waiting.isEmpty());

        for (Map<String, String> line : concat(compute, waiting)) {
            Assert.assertTrue("invocations: " + line, number(line, "n") >= 1);
            Assert.assertTrue("handler time: " + line, number(line, "handler") >= 0);
            if (line.containsKey("cpu")) {
                Assert.assertTrue("the CPU time between invocations: " + line, number(line, "idle") >= 0);
            }
            if (line.containsKey("rss")) {
                Assert.assertTrue("peak memory: " + line, number(line, "rss") > 0);
            }
        }
        // the instance of the computing function, or of all functions, started cold
        Assert.assertTrue("a cold start in the statistics: " + all,
                all.stream().anyMatch(line -> number(line, "cold") >= 1));
        long waitHandler = waiting.stream().mapToLong(line -> number(line, "handler")).max().orElse(0);
        Assert.assertTrue("the waiting function's handler time covers its wait: " + waiting,
                waitHandler >= WAIT_MILLIS);

        // CPU time where the instance runs only this function
        List<Map<String, String>> ownCompute = compute.stream().filter(l -> !l.containsKey("fns") && l.containsKey("cpu")).toList();
        if (!ownCompute.isEmpty()) {
            Assert.assertTrue("the computing function's CPU time: " + ownCompute,
                    ownCompute.stream().anyMatch(line -> number(line, "cpu") >= MIN_CPU));
        }
        // a cold invocation also loads and compiles the classes it uses, which takes about as much
        // CPU as its wait (measured on GCP: 620 to 660 ms within 1200 ms), so only warm lines count
        List<Map<String, String>> ownWait = waiting.stream()
                .filter(l -> !l.containsKey("fns") && l.containsKey("cpu") && number(l, "cold") < number(l, "n"))
                .toList();
        for (Map<String, String> line : ownWait) {
            Assert.assertTrue("the waiting function computes for less than half its time: " + line,
                    number(line, "cpu") * 2 <= number(line, "handler"));
        }
        System.out.println("📊 CPU checked on " + (ownCompute.size() + ownWait.size()) + " lines of single-function instances");

        if (context.supportedCapabilities().contains(CapabilityAwareTest.NATIVE_METRICS)) {
            checkMetrics(context, since);
        }
    }

    /** The computing function is listed for native metrics: its windows reach the metrics service. */
    private static void checkMetrics(TestContext context, java.time.Instant since) throws InterruptedException {
        List<Double> invocations = List.of();
        List<Double> cpu = List.of();
        // metrics become readable a few minutes after they were sent
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            invocations = context.fetchMetric(COMPUTE, "Invocations", since);
            cpu = context.fetchMetric(COMPUTE, "CpuTime", since);
            if (!invocations.isEmpty() && !cpu.isEmpty()) {
                break;
            }
            System.out.println("📊 No metrics yet (attempt " + attempt + ")");
            Thread.sleep(30_000);
        }
        System.out.println("📊 metrics of " + COMPUTE + ": Invocations " + invocations + ", CpuTime " + cpu);
        Assert.assertTrue("the invocations of " + COMPUTE + " as a metric: " + invocations,
                invocations.stream().mapToDouble(Double::doubleValue).sum() >= 1);
        Assert.assertTrue("the CPU time of " + COMPUTE + " as a metric: " + cpu,
                cpu.stream().mapToDouble(Double::doubleValue).sum() > 0);
    }

    /** The CLOUDHOPPER-STATS lines of a function (all of them for ""), as field maps. */
    static List<Map<String, String>> stats(List<String> logs, String function) {
        List<Map<String, String>> lines = new ArrayList<>();
        for (String log : logs) {
            int start = log.indexOf("CLOUDHOPPER-STATS ");
            if (start < 0) {
                continue;
            }
            Map<String, String> fields = new HashMap<>();
            for (String field : log.substring(start).trim().split("\\s+")) {
                int eq = field.indexOf('=');
                if (eq > 0) {
                    fields.put(field.substring(0, eq), field.substring(eq + 1));
                }
            }
            if (function.isEmpty() || fields.getOrDefault("fn", "").endsWith("/" + function)) {
                lines.add(fields);
            }
        }
        return lines;
    }

    private static long number(Map<String, String> line, String field) {
        try {
            return Long.parseLong(line.getOrDefault(field, "-1").replaceAll("[^0-9-]", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)));
    }
}
