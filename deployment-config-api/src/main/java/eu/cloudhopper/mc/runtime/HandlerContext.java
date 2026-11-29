package eu.cloudhopper.mc.runtime;

import java.util.Map;

/*-
 * #%L
 * deployment-config-api - a library from the "Cloudhopper" project.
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
 * Provides runtime information about the current function invocation.
 * <p>
 * This context is passed to every {@link CloudRequestHandler} and includes
 * platform-specific metadata such as request ID, function name, and resource limits.
 * Implementations of this interface are provided by the platform adapter
 * (e.g., AWS Lambda or Azure Functions).
 *
 * <p>{@link #getFunctionId()}, {@link #getTarget()}, {@link #getRegion()} and
 * {@link #isColdStart()} are the same on every target; the generated deployment configuration
 * sets the environment variables they read ({@code CLOUDHOPPER_PROJECT}, {@code CLOUDHOPPER_FUNCTION_ID},
 * {@code CLOUDHOPPER_TARGET}, {@code CLOUDHOPPER_REGION}).</p>
 */
public interface HandlerContext {

    /**
     * The function's ID: the name in {@code @Function}, the same on every target and in the tag
     * {@code cloudhopper:function} of the deployed function. {@link #getFunctionName()} is the
     * name on the platform, which may carry a prefix.
     *
     * @return the function ID, or {@code null} if it is not known (e.g. outside a generated
     *         deployment)
     */
    default String getFunctionId() {
        return RuntimeEnvironment.get("CLOUDHOPPER_FUNCTION_ID");
    }

    /**
     * The project the function belongs to: the Maven property {@code cloudhopper.project}
     * (in projects from the archetype {@code <groupId>.<artifactId>}), else the
     * {@code artifactId}; the same as in the tag {@code cloudhopper:project}. Together with
     * {@link #getFunctionId()} it identifies the function.
     *
     * @return the project ID, or {@code null} if it is not known (e.g. outside a generated
     *         deployment)
     */
    default String getProject() {
        return RuntimeEnvironment.get("CLOUDHOPPER_PROJECT");
    }

    /**
     * The target the function runs on: the ID of the generator of its deployment configuration,
     * e.g. {@code aws-terraform}, {@code gcp-terraform}, {@code knative}.
     *
     * @return the target, or {@code null} if it is not known (e.g. outside a generated deployment)
     */
    default String getTarget() {
        return RuntimeEnvironment.get("CLOUDHOPPER_TARGET");
    }

    /**
     * The region the function runs in, e.g. {@code eu-central-1} on AWS or
     * {@code europe-west3} on GCP.
     *
     * @return the region; empty on targets without one (Knative, Spring Boot)
     */
    default java.util.Optional<String> getRegion() {
        String region = RuntimeEnvironment.get("CLOUDHOPPER_REGION");
        return java.util.Optional.ofNullable(region != null ? region : RuntimeEnvironment.get("AWS_REGION"));
    }

    /**
     * Whether this is the first invocation in this instance of the function (the process). The
     * priming of a SnapStart snapshot and of {@code @OnPrime} methods does not count; an
     * instance restored from a snapshot counts its first invocation as a cold start. On targets
     * that run several functions in one instance (Azure, Scaleway, Knative, Spring Boot), only
     * the first invocation of any of them is one.
     *
     * @return {@code true} for the first invocation of the instance
     */
    default boolean isColdStart() {
        return false;
    }

    /**
     * @return the unique ID of the current request
     */
    String getRequestId();

    /**
     * @return the name of the deployed function
     */
    String getFunctionName();

    /**
     * @return the version of the function
     */
    String getFunctionVersion();

    /**
     * @return the fully qualified ARN (or platform-specific equivalent) of the invoked function
     * @deprecated AWS only: {@code null} or a platform-specific value on the other targets.
     *             Use {@link #getFunctionId()}, {@link #getTarget()} and {@link #getRegion()}.
     */
    @Deprecated(since = "1.12")
    String getInvokedFunctionArn();

    /**
     * @return the name of the log group for this function
     * @deprecated AWS only: {@code null} or a platform-specific value on the other targets.
     *             Use {@link #getFunctionId()}, {@link #getTarget()} and {@link #getRegion()}.
     */
    @Deprecated(since = "1.12")
    String getLogGroupName();

    /**
     * @return the name of the log stream associated with this invocation
     * @deprecated AWS only: {@code null} or a platform-specific value on the other targets.
     *             Use {@link #getFunctionId()}, {@link #getTarget()} and {@link #getRegion()}.
     */
    @Deprecated(since = "1.12")
    String getLogStreamName();

    /**
     * @return the remaining time available to the function in milliseconds
     */
    long getRemainingTimeInMillis();

    /**
     * @return the memory limit for the function in megabytes
     */
    int getMemoryLimitInMB();

    /**
     * Returns the metadata of the event that invoked the function.
     *
     * <p>Functions usually declare a parameter of type {@link EventMetadata} instead of calling
     * this method.</p>
     *
     * @return the event metadata, or {@code null} if the invocation was not an event
     *         (for example an HTTP request or a schedule)
     */
    default EventMetadata getEventMetadata() {
        return null;
    }
}