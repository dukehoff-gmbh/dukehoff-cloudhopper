package eu.cloudhopper.mc.runtime;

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

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Checks the caller's token on routes with {@code @HttpTrigger(authenticated = true)}; the
 * generated handlers call it before the function. Configuration properties of the deployment:
 *
 * <ul>
 *   <li>{@code cloudhopper.auth.issuer} (required): the issuer of the OpenID Connect provider,
 *       exactly as in the tokens' {@code iss} claim, e.g.
 *       {@code https://cognito-idp.eu-central-1.amazonaws.com/eu-central-1_AbC123}</li>
 *   <li>{@code cloudhopper.auth.audience} (required): the expected {@code aud} claim (for access
 *       tokens of Amazon Cognito: the {@code client_id} of the app client)</li>
 *   <li>{@code cloudhopper.auth.jwks-uri}: the address of the provider's key set; without it, the
 *       {@code jwks_uri} of {@code <issuer>/.well-known/openid-configuration}</li>
 *   <li>{@code cloudhopper.auth.jwks}: the key set itself as JSON (or Base64-encoded JSON), for
 *       providers the functions cannot reach; then nothing is fetched</li>
 *   <li>{@code cloudhopper.auth.emulator}: {@code true} accepts the unsigned tokens of the
 *       Firebase Auth emulator, for local runs and tests only. It takes effect only where the
 *       runtime allows it ({@link #allowEmulatorTokens()}, the Spring Boot runtime does) and the
 *       environment variable {@code FIREBASE_AUTH_EMULATOR_HOST} is set; issuer, audience and
 *       expiry are still checked</li>
 * </ul>
 *
 * <p>No token: {@code 401} with {@code WWW-Authenticate: Bearer}; an invalid or expired token:
 * {@code 401}; a valid token without a required scope: {@code 403}. The reason goes to the log,
 * not to the client.</p>
 */
public final class Authenticator {

    /** The issuer of the tokens. */
    public static final String ISSUER = "cloudhopper.auth.issuer";
    /** The audience of the tokens. */
    public static final String AUDIENCE = "cloudhopper.auth.audience";
    /** The address of the key set. */
    public static final String JWKS_URI = "cloudhopper.auth.jwks-uri";
    /** The key set as JSON. */
    public static final String JWKS = "cloudhopper.auth.jwks";
    /**
     * Claims every token must have, as comma-separated {@code name=value} pairs, e.g.
     * {@code token_use=access} so that an Amazon Cognito ID token of the same app client is
     * refused. A claim with a list value must contain the value.
     */
    public static final String REQUIRED_CLAIMS = "cloudhopper.auth.required-claims";

    /**
     * {@code true} accepts the unsigned tokens of the Firebase Auth emulator, see
     * {@link #emulatorTokensAccepted()}.
     */
    public static final String EMULATOR = "cloudhopper.auth.emulator";
    /** The environment variable the Firebase SDKs use for the Auth emulator. */
    public static final String EMULATOR_HOST = "FIREBASE_AUTH_EMULATOR_HOST";

    private static final Logger LOG = Logger.getLogger(Authenticator.class.getName());

    private static volatile boolean emulatorAllowed;
    static volatile java.util.function.Function<String, String> environment = System::getenv;

    private static volatile Cached cached;
    private static final java.util.concurrent.atomic.AtomicBoolean prefetching =
            new java.util.concurrent.atomic.AtomicBoolean();

    private record Cached(List<Object> settings, JwtVerifier verifier) {
    }

    /**
     * Lets {@link #EMULATOR} take effect in this runtime. Called by runtimes that run locally (the
     * Spring Boot runtime); the cloud runtimes never call it, so the property has no effect there.
     */
    public static void allowEmulatorTokens() {
        emulatorAllowed = true;
    }

    /**
     * @return whether unsigned tokens of the Firebase Auth emulator are accepted: the runtime
     *         allows it, {@link #EMULATOR} is {@code true} and {@link #EMULATOR_HOST} is set
     */
    public static boolean emulatorTokensAccepted() {
        return emulatorAllowed && emulatorRequested() && emulatorHostSet();
    }

    /** @return whether {@link #EMULATOR} is {@code true} */
    public static boolean emulatorRequested() {
        return ConfigProvider.getConfig().getOptionalValue(EMULATOR, Boolean.class).orElse(false);
    }

    /** @return whether {@link #EMULATOR_HOST} is set */
    public static boolean emulatorHostSet() {
        String host = environment.apply(EMULATOR_HOST);
        return host != null && !host.isBlank();
    }

    private Authenticator() {
    }

    /**
     * Verifies the bearer token of a request.
     *
     * @param headers the request headers, keyed case-insensitively
     * @param scopes  the scopes the token must have
     * @return the claims of the token
     * @throws HttpStatusException 401 without a valid token, 403 without a required scope
     * @throws IllegalStateException if the issuer or audience is not configured, or the keys
     *         cannot be fetched
     */
    public static Claims authenticate(Map<String, String> headers, String... scopes) {
        String authorization = headers == null ? null : headers.get("Authorization");
        if (authorization == null || authorization.isBlank()) {
            throw new HttpStatusException(401, "Authentication required").header("WWW-Authenticate", "Bearer");
        }
        String value = authorization.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw invalid("not a bearer token");
        }
        Claims claims;
        try {
            claims = verifier().verify(value.substring(7).trim());
        } catch (JwtVerifier.InvalidTokenException e) {
            throw invalid(e.getMessage());
        }
        String missing = missingRequiredClaim(claims,
                ConfigProvider.getConfig().getOptionalValue(REQUIRED_CLAIMS, String.class).orElse(""));
        if (missing != null) {
            throw invalid("of " + JwtVerifier.printable(claims.getSubject()) + ": " + missing);
        }
        List<String> granted = claims.getScopes();
        for (String scope : scopes) {
            if (!granted.contains(scope)) {
                LOG.log(Level.INFO, "Token of " + JwtVerifier.printable(claims.getSubject()) + " refused: scope "
                        + scope + " missing");
                throw new HttpStatusException(403, "Insufficient scope").header("WWW-Authenticate",
                        "Bearer error=\"insufficient_scope\", scope=\"" + String.join(" ", scopes) + "\"");
            }
        }
        return claims;
    }

    /**
     * @param claims   the claims of a valid token
     * @param required the value of {@link #REQUIRED_CLAIMS}
     * @return why the token lacks a required claim, or {@code null} if it has all of them
     */
    static String missingRequiredClaim(Claims claims, String required) {
        for (String pair : required.split(",")) {
            if (pair.isBlank()) {
                continue;
            }
            int separator = pair.indexOf('=');
            if (separator <= 0) {
                throw new IllegalStateException(REQUIRED_CLAIMS + " needs name=value pairs, not: " + pair.trim());
            }
            String name = pair.substring(0, separator).trim();
            String value = pair.substring(separator + 1).trim();
            Object actual = claims.get(name);
            boolean matches = actual instanceof java.util.Collection<?> values
                    ? values.stream().anyMatch(v -> value.equals(String.valueOf(v)))
                    : actual != null && value.equals(String.valueOf(actual));
            if (!matches) {
                return "claim " + name + " is not " + value;
            }
        }
        return null;
    }

    /** How long the first handler waits for the keys while the function instance starts. */
    static final java.time.Duration PREFETCH_WAIT = java.time.Duration.ofSeconds(5);

    /**
     * Fetches the issuer's keys while the function instance starts, so that the first request
     * does not wait for them. The generated handlers of authenticated routes call this when they
     * are created; only the first call does anything. It waits at most {@link #PREFETCH_WAIT}:
     * AWS Lambda gives a small function more CPU during its initialization (limited to 10 seconds)
     * than during a request, so the TLS connection to the issuer is set up while that lasts. A
     * fetch that takes longer goes on in the background. Without the configuration, or when the
     * issuer cannot be reached, the first request fetches the keys as before and reports the
     * problem.
     */
    public static void prefetchKeys() {
        if (!prefetching.compareAndSet(false, true)) {
            return;
        }
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        Thread fetch = Thread.ofPlatform().daemon().name("cloudhopper-auth-keys").start(() -> {
            Thread.currentThread().setContextClassLoader(loader);
            try {
                verifier().prefetch();
            } catch (RuntimeException | LinkageError e) {
                LOG.log(Level.FINE, "The keys of the issuer were not fetched in advance: " + e.getMessage());
            }
        });
        try {
            fetch.join(PREFETCH_WAIT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpStatusException invalid(String reason) {
        LOG.log(Level.INFO, "Token refused: " + reason);
        return new HttpStatusException(401, "Invalid token")
                .header("WWW-Authenticate", "Bearer error=\"invalid_token\"");
    }

    private static JwtVerifier verifier() {
        Config config = ConfigProvider.getConfig();
        String issuer = required(config, ISSUER);
        String audience = required(config, AUDIENCE);
        String jwks = config.getOptionalValue(JWKS, String.class).filter(v -> !v.isBlank()).orElse(null);
        String jwksUri = config.getOptionalValue(JWKS_URI, String.class).filter(v -> !v.isBlank()).orElse(null);
        boolean emulator = emulatorTokensAccepted();
        List<Object> settings = java.util.Arrays.asList(issuer, audience, jwks, jwksUri, emulator);
        Cached current = cached;
        if (current == null || !current.settings().equals(settings)) {
            JwtVerifier.KeySource keys = jwks != null
                    ? JwtVerifier.fixed(jwks)
                    : new JwtVerifier.RemoteKeys(issuer, jwksUri, Clock.systemUTC());
            current = new Cached(settings, new JwtVerifier(issuer, audience, keys, Clock.systemUTC(), emulator));
            cached = current;
        }
        return current.verifier();
    }

    private static String required(Config config, String name) {
        return config.getOptionalValue(name, String.class).filter(v -> !v.isBlank())
                .orElseThrow(() -> new IllegalStateException("A route requires authentication, but " + name
                        + " is not configured (environment variable "
                        + name.replaceAll("[^A-Za-z0-9]", "_").toUpperCase(java.util.Locale.ROOT) + ")"));
    }

    static void reset() {
        cached = null;
        prefetching.set(false);
        emulatorAllowed = false;
        environment = System::getenv;
    }
}
