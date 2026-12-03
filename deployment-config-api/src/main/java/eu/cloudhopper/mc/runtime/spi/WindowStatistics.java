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
 * The statistics of one function in one window of an instance: the values of a
 * {@code CLOUDHOPPER-STATS} line (see "Statistics and warnings" in the docs). Values that the
 * instance cannot measure are {@code -1}.
 *
 * @param project       the project ({@code CLOUDHOPPER_PROJECT})
 * @param functionId    the function ID
 * @param endMillis     the end of the window, epoch milliseconds
 * @param windowSeconds the length of the window
 * @param invocations   the invocations that ended in the window
 * @param handlerMillis the wall-clock time of these invocations
 * @param cpuMillis     the CPU time of the process during them; -1 if unknown
 * @param idleMillis    this function's share of the CPU time between invocations; -1 if unknown
 * @param coldStarts    the cold starts among them
 * @param initMillis    the time from the start of the instance to the first invocation; -1 without a cold start
 * @param memoryPeakMb  the peak resident memory of the instance; -1 if unknown
 * @param functions     the functions with invocations in the window of this instance
 */
public record WindowStatistics(String project, String functionId, long endMillis, long windowSeconds,
        int invocations, long handlerMillis, long cpuMillis, long idleMillis, int coldStarts,
        long initMillis, long memoryPeakMb, int functions) {
}
