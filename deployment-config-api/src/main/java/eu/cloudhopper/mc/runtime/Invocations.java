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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reports the invocations of an instance to the {@link InvocationObserver}s: the built-in
 * statistics line ({@code CLOUDHOPPER-STATS}, see the docs) and those found with
 * {@link ServiceLoader}. Used by the providers around every call of function code:
 *
 * <pre>{@code
 * try (Invocations.Invocation invocation = Invocations.start(functionId)) {
 *     return handler.handleRequest(input, context);
 * }
 * }</pre>
 */
public final class Invocations {

    private static final AtomicBoolean FIRST = new AtomicBoolean(true);
    private static volatile List<InvocationObserver> observers;

    private Invocations() {
    }

    /** A running invocation; {@link #close()} ends it. */
    public static final class Invocation implements AutoCloseable {

        private final String functionId;
        private final long start = System.nanoTime();

        private Invocation(String functionId) {
            this.functionId = functionId;
        }

        @Override
        public void close() {
            long duration = System.nanoTime() - start;
            for (InvocationObserver observer : observers()) {
                try {
                    observer.finished(functionId, duration);
                } catch (RuntimeException | LinkageError e) {
                    failed(observer, e);
                }
            }
        }
    }

    /**
     * Starts an invocation.
     *
     * @param functionId the function ID, or {@code null} for the one of the deployment
     *                   ({@code CLOUDHOPPER_FUNCTION_ID})
     * @return the invocation, to be closed when the function code has returned or thrown
     */
    public static Invocation start(String functionId) {
        String id = functionId != null && !functionId.isBlank() ? functionId.toLowerCase(Locale.ROOT)
                : java.util.Objects.requireNonNullElse(RuntimeEnvironment.get("CLOUDHOPPER_FUNCTION_ID"), "unknown")
                        .toLowerCase(Locale.ROOT);
        boolean coldStart = FIRST.getAndSet(false);
        for (InvocationObserver observer : observers()) {
            try {
                observer.started(id, coldStart);
            } catch (RuntimeException | LinkageError e) {
                failed(observer, e);
            }
        }
        return new Invocation(id);
    }

    /** The instance waits for the next invocation; see {@link InvocationObserver#idle()}. */
    public static void idle() {
        for (InvocationObserver observer : observers()) {
            try {
                observer.idle();
            } catch (RuntimeException | LinkageError e) {
                failed(observer, e);
            }
        }
    }

    /** The instance has been restored from a SnapStart snapshot. */
    public static void restored() {
        FIRST.set(true);
        for (InvocationObserver observer : observers()) {
            try {
                observer.restored();
            } catch (RuntimeException | LinkageError e) {
                failed(observer, e);
            }
        }
    }

    /** Passes a window of the statistics to an observer. */
    static void window(InvocationObserver observer, eu.cloudhopper.mc.runtime.spi.WindowStatistics window) {
        try {
            observer.window(window);
        } catch (RuntimeException | LinkageError e) {
            failed(observer, e);
        }
    }

    private static List<InvocationObserver> observers() {
        List<InvocationObserver> result = observers;
        if (result == null) {
            synchronized (Invocations.class) {
                result = observers;
                if (result == null) {
                    List<InvocationObserver> loaded = new ArrayList<>();
                    try {
                        ServiceLoader.load(InvocationObserver.class, Invocations.class.getClassLoader())
                                .forEach(loaded::add);
                    } catch (ServiceConfigurationError e) {
                        System.err.println("Cloudhopper: cannot load an InvocationObserver: " + e);
                    }
                    String metrics = RuntimeEnvironment.get("CLOUDHOPPER_METRICS");
                    if (loaded.isEmpty() && metrics != null && !metrics.isBlank() && !metrics.trim().equalsIgnoreCase("off")) {
                        System.err.println("Cloudhopper: CLOUDHOPPER_METRICS=" + metrics.trim()
                                + " is ignored: no metrics module (e.g. provider-aws-metrics) is on the classpath");
                    }
                    result = new ArrayList<>();
                    // the statistics first: they end a window before the others see the end of the invocation
                    InvocationStats stats = InvocationStats.fromEnvironment(loaded);
                    if (stats != null) {
                        result.add(stats);
                    }
                    result.addAll(loaded);
                    observers = result = List.copyOf(result);
                }
            }
        }
        return result;
    }

    private static final java.util.Set<Class<?>> REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** An observer must never break a function: its errors are reported once and ignored. */
    private static void failed(InvocationObserver observer, Throwable e) {
        if (REPORTED.add(observer.getClass())) {
            System.err.println("Cloudhopper: " + observer.getClass().getName() + " failed: " + e);
        }
    }
}
