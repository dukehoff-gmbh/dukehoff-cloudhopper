package eu.cloudhopper.mc.runtime;

/*-
 * #%L
 * Cloudhopper: Deployment Configuration API - a library from the "Cloudhopper" project.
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The built-in statistics of an instance: aggregates its invocations and writes at most one
 * {@code CLOUDHOPPER-STATS} line per function and window to stdout, and a {@code CLOUDHOPPER-WARN}
 * line once per condition when the instance runs close to its memory limit or is CPU-throttled.
 * <p>
 * The line is written after an invocation, never from a background thread: Lambda freezes an
 * instance after the response, other platforms throttle CPU outside requests. The first window
 * ends after the first invocation, so that a cold start is reported even if the instance gets
 * no second one.
 * <p>
 * {@code cpu} is the CPU time of the process while invocations of the function ran; when
 * invocations of several functions overlap, the CPU of that time is split between them by the
 * number of their running invocations. {@code idle} is the CPU time of the instance between
 * invocations (JIT compilation, garbage collection, background threads), which only exists where
 * the platform does not freeze the instance between requests; it is split between the functions
 * of the window by their handler time.
 * <p>
 * {@code CLOUDHOPPER_STATS=off} (or the system property {@code cloudhopper.stats}) turns the line and
 * the warnings off; {@code CLOUDHOPPER_STATS_WINDOW} ({@code cloudhopper.stats.window}) sets the
 * window in seconds. The other observers receive every window ({@link InvocationObserver#window}),
 * also with the line turned off.
 */
final class InvocationStats implements InvocationObserver {

    /** The window if none is configured, in seconds. */
    static final int DEFAULT_WINDOW = 60;
    /** The share of the memory limit above which the peak memory is reported. */
    static final double MEMORY_WARNING = 0.9;

    /** What the statistics read from the instance; replaced in tests. */
    interface Sources {
        /** @return a monotonic clock, ns */
        long nanoTime();

        /** @return the epoch time, ms */
        long currentTimeMillis();

        /** @return the epoch time the process started (or the snapshot was restored), ms; -1 if unknown */
        long initStartMillis();

        /** @return the CPU time of the process, ns; -1 if unknown */
        long processCpuNanos();

        /** @return the peak resident memory of the process, KB; -1 if unknown */
        long peakRssKb();

        /** @return the memory limit of the instance, MB; -1 if none or unknown */
        long memoryLimitMb();

        /** @return the number of periods the instance was CPU-throttled in, -1 if unknown */
        long throttledPeriods();
    }

    private static final class FunctionWindow {
        int invocations;
        long handlerNanos;
        long cpuNanos;
        int coldStarts;
        long initMillis = -1;
    }

    private final String project;
    private final long windowNanos;
    private final Sources sources;
    /** Where the lines go; {@code null} if they are turned off. */
    private final Consumer<String> out;
    private final List<InvocationObserver> listeners;

    private final Map<String, FunctionWindow> functions = new TreeMap<>();
    private long windowStart = -1;
    /** The CPU time of the process at the last start, end or flush; -1 before the first invocation or if unknown. */
    private long lastCpu = -1;
    /** The CPU time between invocations in this window. */
    private long idleNanos;
    /** The running invocations, by function; across windows. */
    private final Map<String, Integer> running = new TreeMap<>();
    private boolean firstWindow = true;
    private long initStartMillis;
    private long throttledAtStart = Long.MIN_VALUE;
    private boolean memoryWarned;
    private boolean throttleWarned;
    private final java.util.Set<String> seen = new java.util.TreeSet<>();

    InvocationStats(String project, int windowSeconds, Sources sources, Consumer<String> out) {
        this(project, windowSeconds, sources, out, List.of());
    }

    InvocationStats(String project, int windowSeconds, Sources sources, Consumer<String> out,
            List<InvocationObserver> listeners) {
        this.project = project;
        this.windowNanos = windowSeconds * 1_000_000_000L;
        this.sources = sources;
        this.out = out;
        this.listeners = List.copyOf(listeners);
        this.initStartMillis = sources.initStartMillis();
    }

    /**
     * @param listeners the observers that receive the windows
     * @return the statistics configured by the environment, or {@code null} if the line is turned
     *         off and no observer receives the windows
     */
    static InvocationStats fromEnvironment(List<InvocationObserver> listeners) {
        String setting = setting("CLOUDHOPPER_STATS", "cloudhopper.stats");
        boolean lines = setting == null || !(setting.equalsIgnoreCase("off") || setting.equalsIgnoreCase("false"));
        if (!lines && listeners.isEmpty()) {
            return null;
        }
        int window = DEFAULT_WINDOW;
        String configured = setting("CLOUDHOPPER_STATS_WINDOW", "cloudhopper.stats.window");
        if (configured != null) {
            try {
                window = Math.max(1, Integer.parseInt(configured));
            } catch (NumberFormatException e) {
                System.err.println("Cloudhopper: CLOUDHOPPER_STATS_WINDOW is not a number of seconds: " + configured);
            }
        }
        String project = java.util.Objects.requireNonNullElse(RuntimeEnvironment.get("CLOUDHOPPER_PROJECT"), "unknown");
        return new InvocationStats(project, window, new InstanceSources(), lines ? System.out::println : null, listeners);
    }

    private static String setting(String variable, String property) {
        String value = RuntimeEnvironment.get(variable);
        if (value == null) {
            value = System.getProperty(property);
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public synchronized void started(String functionId, boolean coldStart) {
        long now = sources.nanoTime();
        if (windowStart < 0) {
            windowStart = now;
            if (throttledAtStart == Long.MIN_VALUE) {
                throttledAtStart = sources.throttledPeriods();
            }
        }
        accountCpu();
        running.merge(functionId, 1, Integer::sum);
        seen.add(functionId);
        FunctionWindow function = functions.computeIfAbsent(functionId, id -> new FunctionWindow());
        if (coldStart) {
            function.coldStarts++;
            if (initStartMillis >= 0) {
                function.initMillis = Math.max(0, sources.currentTimeMillis() - initStartMillis);
            }
        }
    }

    @Override
    public synchronized void finished(String functionId, long durationNanos) {
        accountCpu();
        running.computeIfPresent(functionId, (id, n) -> n > 1 ? n - 1 : null);
        FunctionWindow function = functions.computeIfAbsent(functionId, id -> new FunctionWindow());
        function.invocations++;
        function.handlerNanos += durationNanos;
        if (windowStart >= 0 && (firstWindow || sources.nanoTime() - windowStart >= windowNanos)) {
            flush();
        }
    }

    @Override
    public synchronized void restored() {
        // the invocations before the snapshot (priming) are not those of this instance
        functions.clear();
        running.clear();
        windowStart = -1;
        lastCpu = -1;
        idleNanos = 0;
        firstWindow = true;
        initStartMillis = sources.currentTimeMillis();
        throttledAtStart = Long.MIN_VALUE;
    }

    /**
     * Assigns the CPU time since the last event: to the running invocations, in equal parts per
     * invocation, or to {@code idle} when none runs. The CPU before the first invocation is the
     * start of the instance, which {@code init} reports.
     */
    private void accountCpu() {
        long cpu = sources.processCpuNanos();
        if (cpu < 0) {
            lastCpu = -1;
            return;
        }
        if (lastCpu >= 0) {
            long delta = Math.max(0, cpu - lastCpu);
            int total = running.values().stream().mapToInt(Integer::intValue).sum();
            if (total == 0) {
                idleNanos += delta;
            } else {
                running.forEach((id, n) -> functions.computeIfAbsent(id, i -> new FunctionWindow()).cpuNanos
                        += delta * n / total);
            }
        }
        lastCpu = cpu;
    }

    /** Writes the lines of the window and starts the next one. */
    private void flush() {
        long now = sources.nanoTime();
        accountCpu();
        boolean cpuKnown = lastCpu >= 0;
        long peakKb = sources.peakRssKb();
        long seconds = Math.max(0, Math.round((now - windowStart) / 1e9));
        long handlerTotal = functions.values().stream().mapToLong(f -> f.handlerNanos).sum();
        int active = (int) functions.values().stream().filter(f -> f.invocations > 0).count();
        for (Map.Entry<String, FunctionWindow> entry : functions.entrySet()) {
            FunctionWindow f = entry.getValue();
            if (f.invocations == 0) {
                continue;
            }
            // the CPU between invocations belongs to the instance: each function gets the share of its handler time
            long idle = active <= 1 || handlerTotal == 0 ? idleNanos
                    : Math.round(idleNanos * (double) f.handlerNanos / handlerTotal);
            WindowStatistics window = new WindowStatistics(project, entry.getKey(), sources.currentTimeMillis(), seconds,
                    f.invocations, f.handlerNanos / 1_000_000, cpuKnown ? f.cpuNanos / 1_000_000 : -1,
                    cpuKnown ? idle / 1_000_000 : -1, f.coldStarts, f.initMillis,
                    peakKb >= 0 ? (peakKb + 1023) / 1024 : -1, active);
            if (out != null) {
                out.accept(line(window));
            }
            for (InvocationObserver listener : listeners) {
                Invocations.window(listener, window);
            }
        }
        if (out != null) {
            warn(peakKb);
        }
        // a function whose invocations still run keeps the CPU they used so far for its next line
        functions.entrySet().removeIf(e -> e.getValue().invocations > 0 || !running.containsKey(e.getKey()));
        idleNanos = 0;
        windowStart = now;
        firstWindow = false;
    }

    /** The {@code CLOUDHOPPER-STATS} line of a window. */
    static String line(WindowStatistics w) {
        StringBuilder line = new StringBuilder("CLOUDHOPPER-STATS v=1 fn=").append(w.project()).append('/')
                .append(w.functionId()).append(" window=").append(w.windowSeconds()).append(" n=").append(w.invocations());
        if (w.cpuMillis() >= 0) {
            line.append(" cpu=").append(w.cpuMillis());
            line.append(" idle=").append(w.idleMillis());
        }
        line.append(" handler=").append(w.handlerMillis());
        line.append(" cold=").append(w.coldStarts());
        if (w.initMillis() >= 0) {
            line.append(" init=").append(w.initMillis());
        }
        if (w.memoryPeakMb() >= 0) {
            line.append(" rss=").append(w.memoryPeakMb());
        }
        if (w.functions() > 1) {
            line.append(" fns=").append(w.functions());
        }
        return line.toString();
    }

    private void warn(long peakKb) {
        String functionList = String.join(",", seen);
        if (!memoryWarned && peakKb >= 0) {
            long limit = sources.memoryLimitMb();
            long peakMb = (peakKb + 1023) / 1024;
            if (limit > 0 && peakMb > MEMORY_WARNING * limit) {
                memoryWarned = true;
                out.accept(String.format(Locale.ROOT,
                        "CLOUDHOPPER-WARN v=1 project=%s functions=%s memory peak=%d limit=%d: the instance uses more than %d%% of its memory",
                        project, functionList, peakMb, limit, Math.round(MEMORY_WARNING * 100)));
            }
        }
        if (!throttleWarned && throttledAtStart >= 0) {
            long throttled = sources.throttledPeriods();
            if (throttled > throttledAtStart) {
                throttleWarned = true;
                out.accept(String.format(Locale.ROOT,
                        "CLOUDHOPPER-WARN v=1 project=%s functions=%s cpu throttled=%d: the instance was CPU-throttled",
                        project, functionList, throttled - throttledAtStart));
            }
        }
    }

    /** The values of this process and its container, from the JVM, /proc and the cgroup. */
    static final class InstanceSources implements Sources {

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public long currentTimeMillis() {
            return System.currentTimeMillis();
        }

        @Override
        public long initStartMillis() {
            try {
                return ProcessHandle.current().info().startInstant().map(java.time.Instant::toEpochMilli).orElse(-1L);
            } catch (RuntimeException e) {
                return -1;
            }
        }

        @Override
        public long processCpuNanos() {
            try {
                if (java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                        instanceof com.sun.management.OperatingSystemMXBean os) {
                    long cpu = os.getProcessCpuTime();
                    if (cpu >= 0) {
                        return cpu;
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                // fall back to the process handle
            }
            try {
                return ProcessHandle.current().info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(-1L);
            } catch (RuntimeException e) {
                return -1;
            }
        }

        @Override
        public long peakRssKb() {
            return statusValue("VmHWM:");
        }

        @Override
        public long memoryLimitMb() {
            String lambda = RuntimeEnvironment.get("AWS_LAMBDA_FUNCTION_MEMORY_SIZE");
            if (lambda != null) {
                try {
                    return Long.parseLong(lambda);
                } catch (NumberFormatException e) {
                    // the cgroup then
                }
            }
            long bytes = number(read("/sys/fs/cgroup/memory.max"));
            if (bytes < 0) {
                bytes = number(read("/sys/fs/cgroup/memory/memory.limit_in_bytes"));
            }
            // cgroup v1 reports "no limit" as a huge number
            return bytes <= 0 || bytes >= (1L << 50) ? -1 : bytes / (1024 * 1024);
        }

        @Override
        public long throttledPeriods() {
            for (String file : new String[] {"/sys/fs/cgroup/cpu.stat", "/sys/fs/cgroup/cpu/cpu.stat",
                    "/sys/fs/cgroup/cpu,cpuacct/cpu.stat"}) {
                String stat = read(file);
                if (stat != null) {
                    for (String line : stat.split("\n")) {
                        if (line.startsWith("nr_throttled ")) {
                            return number(line.substring("nr_throttled ".length()));
                        }
                    }
                }
            }
            return -1;
        }

        private static long statusValue(String key) {
            String status = read("/proc/self/status");
            if (status != null) {
                for (String line : status.split("\n")) {
                    if (line.startsWith(key)) {
                        return number(line.substring(key.length()).replace("kB", ""));
                    }
                }
            }
            return -1;
        }

        private static String read(String file) {
            try {
                Path path = Path.of(file);
                return Files.isReadable(path) ? Files.readString(path) : null;
            } catch (java.io.IOException | RuntimeException e) {
                return null;
            }
        }

        private static long number(String text) {
            if (text == null) {
                return -1;
            }
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }
}
