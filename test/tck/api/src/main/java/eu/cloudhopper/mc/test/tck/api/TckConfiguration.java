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

import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The configuration values the TCK deploys the test functions with: each binding passes them the
 * way its target does (the Terraform variable {@code cloudhopper_config}, container environment
 * variables, Helm values).
 */
public final class TckConfiguration {

    /** Read by the function {@code config} with {@code @ConfigProperty(name = "tck.greeting")}. */
    public static final String GREETING_PROPERTY = "tck.greeting";

    /** The value the TCK sets for {@link #GREETING_PROPERTY}. */
    public static final String GREETING = "hello from the deployment";

    /** Read by the function {@code secret} with {@code @ConfigProperty(name = "tck.secret")}. */
    public static final String SECRET_PROPERTY = "tck.secret";

    /**
     * The value of the secret that the binding stores in the target's secret store and references
     * from the deployment; never part of {@link #VALUES}.
     */
    public static final String SECRET = "a secret from the secret store";

    /** Read by the function {@code projectConfig} with {@code @ConfigProperty(name = "tck.project")}. */
    public static final String PROJECT_PROPERTY = "tck.project";

    /**
     * The value the project's own Terraform sets for {@link #PROJECT_PROPERTY}: the system tests of
     * the Terraform targets create a resource with this value and pass its attribute through the
     * local {@code cloudhopper_extra_config}; never part of {@link #VALUES}.
     */
    public static final String PROJECT_VALUE = "from the project's Terraform";

    /** The issuer of the tokens the functions accept. */
    public static final String ISSUER_PROPERTY = "cloudhopper.auth.issuer";

    /** The key set of the issuer, so that the functions need not fetch it. */
    public static final String JWKS_PROPERTY = "cloudhopper.auth.jwks";

    /**
     * The properties and their values: the greeting, and the identity provider of the
     * authentication test ({@link TckIssuer}).
     */
    public static final Map<String, String> VALUES = Map.of(GREETING_PROPERTY, GREETING,
            ISSUER_PROPERTY, TckIssuer.ISSUER,
            "cloudhopper.auth.audience", TckIssuer.AUDIENCE,
            // Base64: Scaleway does not pass the quotes and braces of JSON in environment variables reliably
            JWKS_PROPERTY, java.util.Base64.getEncoder().encodeToString(
                    TckIssuer.jwks().getBytes(java.nio.charset.StandardCharsets.UTF_8)));

    private TckConfiguration() {
    }

    /** The origin the TCK's CORS policy allows (CorsCompatibilityTest). */
    public static final String CORS_ORIGIN = "https://tck.cloudhopper.example";

    /** The CORS policy of the TCK deployments, as the Terraform variable {@code cloudhopper_cors}. */
    public static final String CORS_TERRAFORM = "{ allow_origins = [\"" + CORS_ORIGIN
            + "\"], allow_methods = [\"GET\", \"POST\"], expose_headers = [\"Location\"], max_age = 60 }";

    /**
     * @return the TCK's CORS policy as the environment variables of the runtime, for targets
     *         without Terraform or Helm value (springboot-http)
     */
    public static Map<String, String> corsEnvironment() {
        return Map.of("CLOUDHOPPER_CORS_ALLOW_ORIGINS", CORS_ORIGIN, "CLOUDHOPPER_CORS_ALLOW_METHODS", "GET,POST",
                "CLOUDHOPPER_CORS_EXPOSE_HEADERS", "Location", "CLOUDHOPPER_CORS_MAX_AGE", "60");
    }

    /**
     * @return the values as environment variables, named as MicroProfile Config looks them up
     *         ({@code tck.greeting} → {@code TCK_GREETING})
     */
    public static Map<String, String> environment() {
        return VALUES.entrySet().stream().collect(Collectors.toMap(
                e -> e.getKey().replaceAll("[^A-Za-z0-9]", "_").toUpperCase(Locale.ROOT), Map.Entry::getValue));
    }

    /**
     * @return the value of the Terraform variable {@code cloudhopper_config}, as HCL/JSON
     */
    public static String terraformVariable() {
        return terraformVariable(java.util.Set.of());
    }

    /**
     * @param without properties the binding sets differently (e.g. through
     *                {@code cloudhopper_extra_config})
     * @return the value of the Terraform variable {@code cloudhopper_config} without these
     *         properties, as HCL/JSON
     */
    public static String terraformVariable(java.util.Set<String> without) {
        return terraformVariable(without, Map.of());
    }

    /**
     * @param without  properties the binding sets differently
     * @param replaced values the binding passes instead of the TCK's, e.g. a reference to the
     *                 parameter store that holds the value
     * @return the value of the Terraform variable {@code cloudhopper_config}, as HCL/JSON
     */
    public static String terraformVariable(java.util.Set<String> without, Map<String, String> replaced) {
        Map<String, String> values = new java.util.TreeMap<>(VALUES);
        values.putAll(replaced);
        return values.entrySet().stream().filter(e -> !without.contains(e.getKey()))
                .map(e -> "\"" + e.getKey() + "\" = \"" + e.getValue().replace("\"", "\\\"") + "\"")
                .collect(Collectors.joining(", ", "{", "}"));
    }

    /**
     * @return the environment for Terraform commands: {@code TF_VAR_cloudhopper_config} and
     *         {@code TF_VAR_cloudhopper_cors}
     */
    public static Map<String, String> terraformEnvironment() {
        return Map.of("TF_VAR_cloudhopper_cors", CORS_TERRAFORM, "TF_VAR_cloudhopper_config", terraformVariable());
    }

    /**
     * @param without properties the binding sets differently
     * @return the environment for Terraform commands without these properties
     */
    public static Map<String, String> terraformEnvironment(java.util.Set<String> without) {
        return Map.of("TF_VAR_cloudhopper_cors", CORS_TERRAFORM, "TF_VAR_cloudhopper_config", terraformVariable(without));
    }

    /**
     * @param without  properties the binding sets differently
     * @param replaced values the binding passes instead of the TCK's
     * @return the environment for Terraform commands
     */
    public static Map<String, String> terraformEnvironment(java.util.Set<String> without, Map<String, String> replaced) {
        return Map.of("TF_VAR_cloudhopper_cors", CORS_TERRAFORM, "TF_VAR_cloudhopper_config", terraformVariable(without, replaced));
    }
}
