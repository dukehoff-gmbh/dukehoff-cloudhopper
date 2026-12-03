package eu.cloudhopper.mc.runtime.spi;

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

/**
 * Observes the invocations of the functions of an instance, for example to measure them. The
 * providers report every invocation through {@link eu.cloudhopper.mc.runtime.Invocations};
 * implementations are found with {@link java.util.ServiceLoader}.
 * <p>
 * The methods run on the invocation's thread and must return quickly; they must not throw.
 * Several invocations may run at the same time on targets that serve several requests per
 * instance.
 */
public interface InvocationObserver {

    /**
     * An invocation starts, before the function code runs.
     *
     * @param functionId the function ID (the {@code @Function} name in lower case)
     * @param coldStart  {@code true} for the first invocation of the instance (or of a restored
     *                   SnapStart snapshot)
     */
    void started(String functionId, boolean coldStart);

    /**
     * An invocation has ended, after the function code has returned or thrown.
     *
     * @param functionId    the function ID
     * @param durationNanos the wall-clock time of the invocation
     */
    void finished(String functionId, long durationNanos);

    /**
     * The instance waits for the next invocation after it has sent the response, where the
     * target allows code to run then (the AWS native runtime). Nothing waits for this method.
     */
    default void idle() {
    }

    /**
     * The built-in statistics have ended a window of a function, at the end of an invocation and
     * before {@link #finished(String, long)} of this observer. Called also when the statistics line
     * is turned off ({@code CLOUDHOPPER_STATS=off}), so that an observer can publish the values
     * elsewhere without measuring them again.
     *
     * @param statistics the values of the window
     */
    default void window(WindowStatistics statistics) {
    }

    /** The instance has been restored from a snapshot (SnapStart); state measured before is void. */
    default void restored() {
    }
}
