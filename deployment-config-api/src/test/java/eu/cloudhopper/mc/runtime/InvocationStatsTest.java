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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.runtime.spi.InvocationObserver;
import eu.cloudhopper.mc.runtime.spi.WindowStatistics;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvocationStatsTest {

    /** A clock and counters the test moves by hand. */
    static class FakeSources implements InvocationStats.Sources {
        long nanos;
        long millis = 1_000_000;
        long initStart = millis - 850;
        long cpu;
        long rssKb = 180 * 1024;
        long limitMb = 512;
        long throttled = -1;

        void advance(long ms, long cpuMs) {
            nanos += ms * 1_000_000;
            millis += ms;
            cpu += cpuMs * 1_000_000;
        }

        @Override public long nanoTime() { return nanos; }
        @Override public long currentTimeMillis() { return millis; }
        @Override public long initStartMillis() { return initStart; }
        @Override public long processCpuNanos() { return cpu; }
        @Override public long peakRssKb() { return rssKb; }
        @Override public long memoryLimitMb() { return limitMb; }
        @Override public long throttledPeriods() { return throttled; }
    }

    private final FakeSources sources = new FakeSources();
    private final List<String> lines = new ArrayList<>();
    private final InvocationStats stats = new InvocationStats("com.example.shop", 60, sources, lines::add);

    private void invoke(String function, boolean cold, long ms, long cpuMs) {
        stats.started(function, cold);
        sources.advance(ms, cpuMs);
        stats.finished(function, ms * 1_000_000);
    }

    @Test
    void theColdStartIsReportedAfterTheFirstInvocation() {
        invoke("pricelist", true, 200, 120);
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=com.example.shop/pricelist window=0 n=1 cpu=120 idle=0 handler=200 cold=1 init=850 rss=180"),
                lines);
    }

    @Test
    void theObserversReceiveTheWindowsAlsoWithoutTheLine() {
        List<WindowStatistics> windows = new ArrayList<>();
        InvocationObserver listener = new InvocationObserver() {
            @Override public void started(String functionId, boolean coldStart) { }
            @Override public void finished(String functionId, long durationNanos) { }
            @Override public void window(WindowStatistics statistics) { windows.add(statistics); }
        };
        sources.limitMb = 190; // above 90 %: the warning belongs to the line
        InvocationStats silent = new InvocationStats("com.example.shop", 60, sources, null, List.of(listener));
        silent.started("pricelist", true);
        sources.advance(200, 120);
        silent.finished("pricelist", 200_000_000);

        assertEquals(List.of(new WindowStatistics("com.example.shop", "pricelist", sources.millis, 0, 1, 200, 120, 0, 1, 850, 180, 1)),
                windows);
        assertEquals("CLOUDHOPPER-STATS v=1 fn=com.example.shop/pricelist window=0 n=1 cpu=120 idle=0 handler=200 cold=1 init=850 rss=180",
                InvocationStats.line(windows.get(0)));
        assertTrue(lines.isEmpty());
    }

    @Test
    void warmInvocationsAreAggregatedPerWindow() {
        invoke("pricelist", true, 200, 120);
        lines.clear();
        for (int i = 0; i < 39; i++) {
            invoke("pricelist", false, 200, 60);
            sources.advance(1300, 0); // frozen between invocations: no CPU
        }
        assertTrue(lines.isEmpty(), "within the window: " + lines);
        sources.advance(2000, 0);
        invoke("pricelist", false, 200, 60);
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=com.example.shop/pricelist window=61 n=40 cpu=2400 idle=0 handler=8000 cold=0 rss=180"),
                lines);
    }

    @Test
    void overlappingInvocationsSplitTheCpuOfTheOverlap() {
        stats.started("a", true);
        stats.started("b", false);
        sources.advance(100, 100);
        stats.finished("b", 25_000_000);
        // the first window ended with b; a, still running, keeps its half for the next one
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=com.example.shop/b window=0 n=1 cpu=50 idle=0 handler=25 cold=0 rss=180"),
                lines);
        lines.clear();
        sources.advance(60_000, 300);
        stats.finished("a", 75_000_000);
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=com.example.shop/a window=60 n=1 cpu=350 idle=0 handler=75 cold=1 init=850 rss=180"),
                lines);
    }

    @Test
    void twoActiveFunctionsSplitTheCpu() {
        invoke("a", true, 10, 10);
        lines.clear();
        stats.started("a", false);
        stats.started("b", false);
        sources.advance(60_000, 400);
        stats.finished("b", 100_000_000);
        // b ends the window: a has not finished yet, so it is not in the line
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=com.example.shop/b window=60 n=1 cpu=200 idle=0 handler=100 cold=0 rss=180"),
                lines);
        lines.clear();
        invoke("b", false, 100, 100);
        stats.finished("a", 300_000_000);
        sources.advance(60_000, 0);
        invoke("b", false, 100, 100);
        assertEquals(List.of(
                "CLOUDHOPPER-STATS v=1 fn=com.example.shop/a window=60 n=1 cpu=250 idle=0 handler=300 cold=0 rss=180 fns=2",
                "CLOUDHOPPER-STATS v=1 fn=com.example.shop/b window=60 n=2 cpu=150 idle=0 handler=200 cold=0 rss=180 fns=2"),
                lines);
    }

    @Test
    void cpuBetweenInvocationsIsIdleNotCpu() {
        invoke("a", true, 200, 120);
        lines.clear();
        invoke("a", false, 100, 60);
        sources.advance(30_000, 450); // JIT and GC while no request runs
        invoke("b", false, 200, 10);
        sources.advance(30_000, 0);
        invoke("a", false, 100, 60);
        assertEquals(List.of(
                "CLOUDHOPPER-STATS v=1 fn=com.example.shop/a window=60 n=2 cpu=120 idle=225 handler=200 cold=0 rss=180 fns=2",
                "CLOUDHOPPER-STATS v=1 fn=com.example.shop/b window=60 n=1 cpu=10 idle=225 handler=200 cold=0 rss=180 fns=2"),
                lines);
    }

    @Test
    void memoryCloseToTheLimitIsReportedOnce() {
        sources.rssKb = 470 * 1024;
        invoke("pricelist", true, 200, 120);
        sources.advance(60_000, 0);
        invoke("pricelist", false, 200, 120);
        List<String> warnings = lines.stream().filter(l -> l.startsWith("CLOUDHOPPER-WARN")).toList();
        assertEquals(List.of("CLOUDHOPPER-WARN v=1 project=com.example.shop functions=pricelist memory peak=470 limit=512: "
                + "the instance uses more than 90% of its memory"), warnings);
    }

    @Test
    void throttlingIsReportedOnce() {
        sources.throttled = 3;
        invoke("a", true, 200, 120);
        sources.throttled = 10;
        sources.advance(60_000, 0);
        invoke("a", false, 200, 120);
        sources.throttled = 20;
        sources.advance(60_000, 0);
        invoke("a", false, 200, 120);
        assertEquals(List.of("CLOUDHOPPER-WARN v=1 project=com.example.shop functions=a cpu throttled=7: "
                + "the instance was CPU-throttled"),
                lines.stream().filter(l -> l.startsWith("CLOUDHOPPER-WARN")).toList());
    }

    @Test
    void unknownValuesAreLeftOut() {
        InvocationStats.Sources none = new FakeSources() {
            @Override public long initStartMillis() { return -1; }
            @Override public long processCpuNanos() { return -1; }
            @Override public long peakRssKb() { return -1; }
        };
        InvocationStats blind = new InvocationStats("p", 60, none, lines::add);
        blind.started("a", true);
        blind.finished("a", 5_000_000);
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=p/a window=0 n=1 handler=5 cold=1"), lines);
    }

    @Test
    void aRestoredSnapshotStartsAfresh() {
        invoke("a", true, 200, 120); // priming before the snapshot
        lines.clear();
        sources.advance(3_600_000, 0);
        stats.restored();
        sources.advance(40, 0);
        invoke("a", true, 100, 50);
        assertEquals(List.of("CLOUDHOPPER-STATS v=1 fn=p/a window=0 n=1 cpu=50 idle=0 handler=100 cold=1 init=40 rss=180"
                .replace("p/a", "com.example.shop/a")), lines);
    }
}
