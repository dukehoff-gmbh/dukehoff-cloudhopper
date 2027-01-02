package eu.cloudhopper.mc.test.tck.api;

/*-
 * #%L
 * test-tck-api - a library from the "Cloudhopper" project.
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

import java.util.List;

public interface TestContext {
    String getHttpUrl(String functionName);
    Object invokeFunctionDirect(String functionName, Object input);
    List<String> fetchLogs(String functionName);

    /**
     * The log lines of a function written since a point in time, so that a test does not read the
     * lines of an earlier run of the same functions. Contexts whose log store keeps no earlier
     * runs return all lines.
     */
    default List<String> fetchLogs(String functionName, java.time.Instant since) {
        return fetchLogs(functionName);
    }
    /**
     * The values of a native metric of a function (namespace {@code Cloudhopper}), summed per
     * minute, since a point in time; empty where the target sends none
     * ({@link CapabilityAwareTest#NATIVE_METRICS}).
     *
     * @param functionName the name given in {@code @Function}
     * @param metric       e.g. {@code Invocations}
     * @param since        the earliest time
     * @return the sums per minute
     */
    default List<Double> fetchMetric(String functionName, String metric, java.time.Instant since) {
        return List.of();
    }

    void deployTestFunctions();
    void cleanupTestFunctions();

    /**
     * Sends a message to the queue an {@code @EventTrigger(source = QUEUE)} function listens to.
     *
     * @param queueName the name given in the annotation
     * @param message   the message body (JSON)
     */
    default void sendQueueMessage(String queueName, String message) {
        throw new UnsupportedOperationException("This binding cannot send queue messages");
    }

    /**
     * Uploads an object to the bucket an {@code @EventTrigger(source = STORAGE)} function listens to.
     *
     * @param bucket  the name given in the annotation
     * @param key     the object key
     * @param content the object content
     */
    default void uploadObject(String bucket, String key, String content) {
        throw new UnsupportedOperationException("This binding cannot upload objects");
    }

    /**
     * Deletes an object uploaded with {@link #uploadObject}, so that the bucket can be destroyed.
     *
     * @param bucket the name given in the annotation
     * @param key    the object key
     */
    default void deleteObject(String bucket, String key) {
        throw new UnsupportedOperationException("This binding cannot delete objects");
    }

    /**
     * The minimum number of instances the platform keeps for a deployed function, as the
     * platform reports it after the deployment (not as the generated configuration requests it).
     *
     * @param functionName the name given in {@code @Function}
     * @return the minimum number of instances
     */
    default int getDeployedMinInstances(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the minimum number of instances");
    }

    /**
     * The maximum number of instances of a deployed function, as the platform reports it after the
     * deployment; on AWS the reserved concurrency.
     *
     * @param functionName the name given in {@code @Function}
     * @return the maximum number of instances
     */
    default int getDeployedMaxInstances(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the maximum number of instances");
    }

    /**
     * The requests an instance of a deployed function serves at the same time, as the platform
     * reports it after the deployment.
     *
     * @param functionName the function ID, the {@code @Function} name in lower case
     * @return the maximum concurrent requests per instance
     */
    default int getDeployedConcurrency(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the concurrency of a function");
    }

    /**
     * The vCPUs of an instance of a deployed function, as the platform reports it after the
     * deployment.
     *
     * @param functionName the function ID, the {@code @Function} name in lower case
     * @return the vCPUs of an instance
     */
    default double getDeployedCpu(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the CPU of a function");
    }

    /**
     * The vendor extensions ({@code @Extension} keys) this target applies; tests of other
     * extensions are skipped.
     *
     * @return the supported extension keys
     */
    default java.util.Set<String> supportedExtensions() {
        return java.util.Set.of();
    }

    /**
     * The capabilities of the deployment beyond the annotations that this target provides,
     * e.g. {@link CapabilityAwareTest#SECRETS}; tests that need others are skipped.
     *
     * @return the capabilities
     */
    default java.util.Set<String> supportedCapabilities() {
        return java.util.Set.of();
    }

    /**
     * The address of the endpoints the platform calls for a function ({@code /events/},
     * {@code /schedules/}, {@code /functions/}), where they are apart from the HTTP routes
     * ({@link CapabilityAwareTest#ENDPOINT_ISOLATION}).
     *
     * @param functionName the name given in {@code @Function}
     * @return scheme and host, without a path
     */
    default String getInternalUrl(String functionName) {
        throw new UnsupportedOperationException("This binding has no separate internal endpoints");
    }

    /**
     * The headers with which the binding calls the endpoints at an internal address
     * ({@link #getInternalUrl}), e.g. {@code Authorization} with an ID token on GCP or
     * {@code X-Auth-Token} with an IAM API key on Scaleway.
     *
     * @param internalUrl the address
     * @return the header names and values
     */
    default java.util.Map<String, String> getInternalHeaders(String internalUrl) {
        throw new UnsupportedOperationException("This binding has no separate internal endpoints");
    }

    /**
     * Whether the version a deployed function's triggers invoke runs with Lambda SnapStart, as the
     * platform reports it after the deployment ({@code x-aws-snapstart}).
     *
     * @param functionName the name given in {@code @Function}
     * @return {@code true} if the version is active, SnapStart is applied and its optimization is on
     */
    default boolean isSnapStartActive(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read SnapStart");
    }

    /**
     * The identity a deployed function runs as, as the platform reports it after the deployment,
     * e.g. the ARN of the execution role on AWS.
     *
     * @param functionName the name given in {@code @Function}
     * @return the platform's identifier of the identity
     */
    default String getDeployedIdentity(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the identity of a function");
    }

    /**
     * The time zone in which the platform evaluates the schedule of a deployed
     * {@code @ScheduledTrigger} function, as the platform reports it after the deployment.
     *
     * @param functionName the name given in {@code @Function}
     * @return the time zone ID, e.g. {@code Europe/Berlin}
     */
    default String getDeployedScheduleTimezone(String functionName) {
        throw new UnsupportedOperationException("This binding cannot read the time zone of a schedule");
    }

    /**
     * The OpenAPI description the HTTP functions are deployed with.
     *
     * @return the OpenAPI document as text
     */
    default String getApiDescription() {
        throw new UnsupportedOperationException("This binding cannot read the API description");
    }

    /**
     * The issuer of the tokens of the authentication test. By default {@link TckIssuer#ISSUER},
     * whose key set the deployment gets as configuration; a binding that publishes the key set
     * under an issuer URL of its own (so that the target's gateway can read it) returns that URL.
     *
     * @return the issuer
     */
    default String getAuthIssuer() {
        return TckIssuer.ISSUER;
    }
}
