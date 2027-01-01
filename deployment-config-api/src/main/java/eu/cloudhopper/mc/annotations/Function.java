package eu.cloudhopper.mc.annotations;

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
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method as a deployable cloud function.
 *
 * <p>The annotated method is discovered during annotation processing, which
 * generates the provider-specific
 * {@link eu.cloudhopper.mc.runtime.CloudRequestHandler} and the deployment
 * artifacts for it &mdash; you no longer implement that interface yourself.
 * Combine {@code @Function} with a trigger such as {@link HttpTrigger} or
 * {@link ScheduledTrigger}, and bind the method parameters with
 * {@link RequestBody}, {@link PathParam}, {@link QueryParam} or
 * {@link HeaderParam}.
 *
 * <p>Example:
 * <pre>{@code
 * @Function(name = "hello")
 * @HttpTrigger(method = "GET", path = "/hello/{name}")
 * public String hello(@PathParam("name") String name) {
 *     return "Hello, " + name;
 * }
 * }</pre>
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
public @interface Function {

    /**
     * Constants representing the attribute names of {@link Function}.
     *
     * These are intended for use by generator implementors when declaring which
     * attributes their generator supports in
     * {@code eu.cloudhopper.mc.generator.api.annotations.GeneratorFeature}.
     *
     * Example usage:
     * <pre>{@code
     * @GeneratorFeature(
     *     supportedAnnotation = Function.class,
     *     supportedAttributes = {
     *         FunctionAttribute.NAME,
     *         FunctionAttribute.MEMORY
     *     }
     * )
     * }</pre>
     *
     * This class is not relevant for application developers and may be ignored
     * in function code.
     */
    public static class FunctionAttribute {

        public static final String NAME = "name";
        public static final String MEMORY = "memory";
        public static final String TIMEOUT = "timeout";
        public static final String MIN_INSTANCES = "minInstances";
        public static final String MAX_INSTANCES = "maxInstances";
        public static final String ARCHITECTURE = "architecture";
        public static final String IDENTITY = "identity";
    }

    /**
     * The unique name of the function in the deployment target.
     *
     * @return the function name
     */
    String name();

    /**
     * The maximum memory allocated to the function (in megabytes). Default is
     * 128 MB.
     *
     * @return the memory limit in MB
     */
    int memory() default 128;

    /**
     * The function timeout in seconds. Defines how long the function may run
     * before being terminated. Default is 30 seconds.
     *
     * @return timeout in seconds
     */
    int timeout() default 30;

    /**
     * The minimum number of instances to keep warm. This enables pre-warming
     * for reduced cold starts on some platforms. Default is 0.
     *
     * @return minimum instance count
     */
    int minInstances() default 0;

    /**
     * The maximum number of instances of the function, the cap on its cost under load: requests
     * beyond it wait or are refused by the platform. Default is 0: no limit of the function's own,
     * the deployment's default ({@code cloudhopper_max_instances}) or the platform's. When set, it
     * must not be less than {@link #minInstances()}.
     * <p>
     * On AWS it is the reserved concurrency of the Lambda function: concurrent executions, which
     * are also taken from the account's pool. On {@code gcp-cloudrun}, the functions of an identity
     * share a service, which gets the smallest maximum of its functions.
     *
     * @return maximum instance count, 0 for no limit of its own
     */
    int maxInstances() default 0;

    /**
     * The identity the function runs as, i.e. the principal its permissions are granted to:
     * an IAM role on AWS, a service account on GCP.
     * <p>
     * Without a value, every function gets an identity of its own. Functions with the same
     * value share one identity. The name is independent of the function name, so it stays stable
     * when a function is renamed; foreign trust policies or IAM bindings that refer to the
     * identity keep working.
     * <p>
     * The generator grants the identity the permissions the function's own triggers need and
     * logging, nothing else. Further permissions are attached to the identity in the project's own
     * deployment configuration.
     * <p>
     * Lowercase letters, digits and hyphens, starting with a letter, at most 32 characters.
     *
     * @return the identity name, or an empty string for an identity of the function's own
     */
    String identity() default "";
    
    /**
     * Register extension attributes, for example vendor specific extensions
     * or unsupported attributes you need for your generator.
     *
     * @return the extension attributes, or an empty array if none
     */
    Extension[] extensions() default {};

}
