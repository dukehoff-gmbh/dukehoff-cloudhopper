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

/**
 * A test that needs capabilities of the deployment beyond the annotations, such as reading
 * secrets; it runs only on targets whose binding lists them in
 * {@link TestContext#supportedCapabilities()}.
 */
public interface CapabilityAwareTest extends FeatureAwareTest {

    /** Secrets referenced by the deployment (Terraform variable {@code cloudhopper_secrets} or the like). */
    String SECRETS = "secrets";

    /**
     * Configuration values from the project's own Terraform (the local
     * {@code cloudhopper_extra_config} in an override file).
     */
    String PROJECT_TERRAFORM_CONFIG = "project-terraform-config";

    /**
     * The platform enforces the declared access of {@code @Bucket} and {@code @Table} per
     * identity (IAM policies), not only the runtime: a function of a read-only identity that
     * bypasses the runtime's check is refused by the platform.
     */
    String PLATFORM_PERMISSIONS = "platform-permissions";

    /**
     * The statistics of the functions listed for it reach the platform's metrics service (AWS:
     * {@code cloudhopper_metrics} and CloudWatch); {@link TestContext#fetchMetric} reads them.
     */
    String NATIVE_METRICS = "native-metrics";

    /**
     * The binding deploys with the TCK's CORS policy ({@code TckConfiguration.CORS_TERRAFORM}
     * or the equivalent Helm value or environment).
     */
    String CORS = "cors";

    /**
     * An HTTP function with a {@code @Function(timeout)} above 15 seconds may take longer than
     * 15 seconds to answer through the binding's HTTP entry point (API gateway, load balancer,
     * ingress). The test function answers after 17 seconds: above the 15 seconds of Google API
     * Gateway's default backend deadline, and with room for a cold start below both the
     * 30-second integration limit of API Gateway HTTP APIs on AWS and the TCK's HTTP client.
     */
    String LONG_HTTP_REQUESTS = "long-http-requests";

    /**
     * A {@code byte[]} body receives binary content (e.g. {@code application/octet-stream}) byte
     * for byte. Text, JSON and form bodies arrive unchanged on every target; the Azure Functions
     * Java worker binds the body either as a string or as bytes, and as a string it decodes
     * binary content as UTF-8.
     */
    String BINARY_REQUEST_BODIES = "binary-request-bodies";

    /**
     * Functions push to browsers over WebSocket ({@code @Push}): the binding deploys what the
     * channel needs (e.g. a gateway service) and the connect and disconnect events reach the
     * {@code @EventTrigger(source = PUSH)} function.
     */
    String PUSH = "push";

    /**
     * The HTTP routes are served apart from the endpoints the platform calls: through the address
     * of a route, {@code /functions/}, {@code /events/} and {@code /schedules/} answer 404; the
     * address of these endpoints ({@link TestContext#getInternalUrl}) answers only the
     * functions of its identity, and only callers the deployment accepts
     * ({@link TestContext#getInternalHeaders}).
     */
    String ENDPOINT_ISOLATION = "endpoint-isolation";

    /**
     * An instance of a function serves several requests at the same time, set per function in
     * the deployment (gcp-terraform: {@code cloudhopper_concurrency_by_function}): the binding
     * deploys the function {@code ping} with {@link #TCK_CONCURRENCY};
     * {@link TestContext#getDeployedConcurrency} and {@link TestContext#getDeployedCpu} read what
     * the platform stores.
     */
    String REQUEST_CONCURRENCY = "request-concurrency";

    /** The concurrency of the function {@code ping} with {@link #REQUEST_CONCURRENCY}. */
    int TCK_CONCURRENCY = 10;

    /**
     * @return the capabilities the test needs, e.g. {@link #SECRETS}
     */
    List<String> requiredCapabilities();
}
