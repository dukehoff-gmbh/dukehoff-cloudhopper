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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * The CORS policy of a deployment, for targets on which the function answers browsers itself
 * (on AWS and Azure the platform does). The generated deployment passes it as environment
 * variables, set from the Terraform variable {@code cloudhopper_cors} or the Helm value
 * {@code cors}:
 * <ul>
 *   <li>{@code CLOUDHOPPER_CORS_ALLOW_ORIGINS}: the allowed origins, comma separated, or {@code *};
 *       without it, no CORS headers are sent</li>
 *   <li>{@code CLOUDHOPPER_CORS_ALLOW_METHODS}, {@code CLOUDHOPPER_CORS_ALLOW_HEADERS}: comma
 *       separated, {@code *} (the default) allows those a preflight asks for</li>
 *   <li>{@code CLOUDHOPPER_CORS_EXPOSE_HEADERS}: response headers the browser may read</li>
 *   <li>{@code CLOUDHOPPER_CORS_MAX_AGE}: seconds a browser may cache a preflight</li>
 *   <li>{@code CLOUDHOPPER_CORS_ALLOW_CREDENTIALS}: {@code true} to allow cookies and
 *       {@code Authorization}; the allowed origin is then always the request's</li>
 * </ul>
 * The system properties {@code cloudhopper.cors.allow-origins} etc. are read if the environment
 * variable is not set.
 *
 * @param allowOrigins     the allowed origins, or {@code *}
 * @param allowMethods     the allowed methods, or {@code *}
 * @param allowHeaders     the allowed request headers, or {@code *}
 * @param exposeHeaders    the response headers a browser may read
 * @param maxAge           seconds a browser may cache a preflight, 0 for the browser's default
 * @param allowCredentials whether a request may carry credentials
 */
public record CorsPolicy(List<String> allowOrigins, List<String> allowMethods, List<String> allowHeaders,
        List<String> exposeHeaders, int maxAge, boolean allowCredentials) {

    private static final String ANY = "*";

    public CorsPolicy {
        allowOrigins = List.copyOf(allowOrigins);
        allowMethods = allowMethods.isEmpty() ? List.of(ANY) : List.copyOf(allowMethods);
        allowHeaders = allowHeaders.isEmpty() ? List.of(ANY) : List.copyOf(allowHeaders);
        exposeHeaders = List.copyOf(exposeHeaders);
    }

    /**
     * @return the policy of the environment variables, empty if no origin is allowed
     */
    public static Optional<CorsPolicy> fromEnvironment() {
        return from(name -> {
            String value = RuntimeEnvironment.get(name);
            if (value == null) {
                String property = System.getProperty(propertyName(name));
                value = property == null || property.isBlank() ? null : property.trim();
            }
            return value;
        });
    }

    /**
     * @param variable an environment variable, e.g. {@code CLOUDHOPPER_CORS_ALLOW_ORIGINS}
     * @return its property name, e.g. {@code cloudhopper.cors.allow-origins}
     */
    public static String propertyName(String variable) {
        return variable.toLowerCase(Locale.ROOT).replaceFirst("^cloudhopper_cors_", "cloudhopper.cors.").replace('_', '-');
    }

    /**
     * @param variables the value of an environment variable by its name, e.g.
     *                  {@code CLOUDHOPPER_CORS_ALLOW_ORIGINS}; {@code null} if it is not set
     * @return the policy of the variables, empty if no origin is allowed
     */
    public static Optional<CorsPolicy> from(UnaryOperator<String> variables) {
        List<String> origins = list(variables.apply("CLOUDHOPPER_CORS_ALLOW_ORIGINS"));
        if (origins.isEmpty()) {
            return Optional.empty();
        }
        String maxAge = variables.apply("CLOUDHOPPER_CORS_MAX_AGE");
        return Optional.of(new CorsPolicy(origins,
                list(variables.apply("CLOUDHOPPER_CORS_ALLOW_METHODS")),
                list(variables.apply("CLOUDHOPPER_CORS_ALLOW_HEADERS")),
                list(variables.apply("CLOUDHOPPER_CORS_EXPOSE_HEADERS")),
                maxAge == null ? 0 : Integer.parseInt(maxAge),
                Boolean.parseBoolean(variables.apply("CLOUDHOPPER_CORS_ALLOW_CREDENTIALS"))));
    }

    private static List<String> list(String value) {
        return value == null ? List.of() : Arrays.stream(value.split(","))
                .map(String::trim).filter(v -> !v.isEmpty()).toList();
    }

    /**
     * @param method  the request's method
     * @param headers the request's headers (names in any case)
     * @return whether the request is a browser's preflight, which the function does not see
     */
    public static boolean isPreflight(String method, Map<String, String> headers) {
        return "OPTIONS".equalsIgnoreCase(method) && header(headers, "Origin") != null
                && header(headers, "Access-Control-Request-Method") != null;
    }

    /**
     * The headers of the answer to a preflight: empty if the origin, the method or a header
     * is not allowed, so that the browser refuses the request.
     *
     * @param headers the preflight's headers (names in any case)
     * @return the headers of the answer (status 204)
     */
    public Map<String, String> preflightHeaders(Map<String, String> headers) {
        String origin = header(headers, "Origin");
        String method = header(headers, "Access-Control-Request-Method");
        String requested = header(headers, "Access-Control-Request-Headers");
        Map<String, String> answer = new LinkedHashMap<>();
        if (!allows(origin) || method == null || !allowsAll(allowMethods, list(method))
                || !allowsAll(allowHeaders, list(requested))) {
            answer.put("Vary", "Origin");
            return answer;
        }
        answer.putAll(responseHeaders(origin));
        answer.put("Access-Control-Allow-Methods", allowMethods.contains(ANY) ? method.trim() : String.join(",", allowMethods));
        if (requested != null && !requested.isBlank()) {
            answer.put("Access-Control-Allow-Headers", allowHeaders.contains(ANY) ? requested.trim() : String.join(",", allowHeaders));
        }
        if (maxAge > 0) {
            answer.put("Access-Control-Max-Age", Integer.toString(maxAge));
        }
        return answer;
    }

    /**
     * @param origin the request's {@code Origin} header, {@code null} without one
     * @return the CORS headers of a response to that origin; empty if it is not allowed
     */
    public Map<String, String> responseHeaders(String origin) {
        Map<String, String> answer = new LinkedHashMap<>();
        if (!allows(origin)) {
            return answer;
        }
        boolean any = allowOrigins.contains(ANY) && !allowCredentials;
        answer.put("Access-Control-Allow-Origin", any ? ANY : origin);
        if (!any) {
            answer.put("Vary", "Origin");
        }
        if (allowCredentials) {
            answer.put("Access-Control-Allow-Credentials", "true");
        }
        if (!exposeHeaders.isEmpty()) {
            answer.put("Access-Control-Expose-Headers", String.join(",", exposeHeaders));
        }
        return answer;
    }

    private boolean allows(String origin) {
        return origin != null && (allowOrigins.contains(ANY) || allowOrigins.stream().anyMatch(origin::equalsIgnoreCase));
    }

    private static boolean allowsAll(List<String> allowed, List<String> requested) {
        return allowed.contains(ANY) || requested.stream().allMatch(r -> allowed.stream().anyMatch(r::equalsIgnoreCase));
    }

    private static String header(Map<String, String> headers, String name) {
        return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }
}
