package eu.cloudhopper.mc.test.functions;

/*-
 * #%L
 * test-functions - a library from the "Cloudhopper" project.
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
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/**
 * Two functions with a known load for the statistics line: one computes for 300 ms of CPU time,
 * one waits for a second without computing.
 */
public class StatsFunctions {

    /** The CPU time the computing function uses, ms. */
    public static final long CPU_MILLIS = 300;
    /** The time the waiting function waits, ms. */
    public static final long WAIT_MILLIS = 1000;

    static volatile long sink;

    // 256 MB: on the smallest memory sizes the platforms give a function only a fraction of a CPU
    @Function(name = "statscpu", memory = 256)
    public String compute() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        boolean threadCpu = threads.isCurrentThreadCpuTimeSupported();
        long start = threadCpu ? threads.getCurrentThreadCpuTime() : System.nanoTime();
        long deadline = System.nanoTime() + 20_000_000_000L;
        long x = 0;
        while (System.nanoTime() < deadline) {
            for (int i = 0; i < 100_000; i++) {
                x += (x * 31) ^ i;
            }
            long now = threadCpu ? threads.getCurrentThreadCpuTime() : System.nanoTime();
            if (now - start >= CPU_MILLIS * 1_000_000) {
                break;
            }
        }
        sink += x;
        return "computed";
    }

    @Function(name = "statswait", memory = 256)
    public String waitASecond() {
        try {
            Thread.sleep(WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "waited";
    }
}
