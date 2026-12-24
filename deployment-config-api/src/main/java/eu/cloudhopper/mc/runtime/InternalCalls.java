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

import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Checks the callers of the endpoints only the platform calls: event deliveries, schedule
 * triggers, direct invocations and the reports of the push gateway. A target that serves them
 * from the same public address as the HTTP routes (e.g. Cloud Run, where access control applies
 * to a whole service, not to a path) configures it; without {@value #ISSUER} every caller is
 * accepted, as before. Configuration properties of the deployment:
 *
 * <ul>
 *   <li>{@value #ISSUER}: the issuer of the callers' ID tokens, e.g. {@code https://accounts.google.com};
 *       its keys come from the {@code jwks_uri} of its discovery document</li>
 *   <li>{@value #AUDIENCES}: the addresses the tokens are issued for, comma-separated, e.g.
 *       {@code https://app-123.europe-west1.run.app}; an entry may contain {@code *} for any
 *       characters except {@code .} and {@code /} in the host. Only scheme and host of the
 *       {@code aud} claim are compared, so a token for a path of the service is accepted</li>
 *   <li>{@value #CALLERS}: the {@code email} claims of the accepted callers, comma-separated,
 *       e.g. the service accounts of the triggers; the claim {@code email_verified} must be true</li>
 * </ul>
 *
 * <p>No token: {@code 401}; an invalid token or another caller: {@code 403}. The reason goes to
 * the log, not to the caller.</p>
 */
public final class InternalCalls {

    /** The issuer of the callers' tokens; unset: every caller is accepted. */
    public static final String ISSUER = "cloudhopper.internal.issuer";
    /** The addresses the tokens are issued for. */
    public static final String AUDIENCES = "cloudhopper.internal.audiences";
    /** The accepted callers by their {@code email} claim. */
    public static final String CALLERS = "cloudhopper.internal.callers";

    private static final Logger LOG = Logger.getLogger(InternalCalls.class.getName());

    private record Cached(List<String> settings, JwtVerifier verifier, List<String> callers) {
    }

    private static volatile Cached cached;

    private InternalCalls() {
    }

    /**
     * @return whether the callers are checked: {@value #ISSUER} is configured
     */
    public static boolean checked() {
        return ConfigProvider.getConfig().getOptionalValue(ISSUER, String.class).filter(v -> !v.isBlank()).isPresent();
    }

    /**
     * Checks the caller of an internal endpoint; does nothing unless {@link #checked()}.
     *
     * @param headers the request headers, keyed case-insensitively
     * @throws HttpStatusException 401 without a token, 403 for an invalid token or another caller
     */
    public static void check(Map<String, String> headers) {
        if (!checked()) {
            return;
        }
        String authorization = headers == null ? null : headers.get("Authorization");
        if (authorization == null || authorization.isBlank()) {
            LOG.log(Level.INFO, "Internal call refused: no token");
            throw new HttpStatusException(401, "Authentication required").header("WWW-Authenticate", "Bearer");
        }
        String value = authorization.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw refused("not a bearer token");
        }
        Cached current = current();
        Claims claims;
        try {
            claims = current.verifier().verify(value.substring(7).trim());
        } catch (JwtVerifier.InvalidTokenException e) {
            throw refused(e.getMessage());
        }
        Object email = claims.get("email");
        Object verified = claims.get("email_verified");
        if (!(email instanceof String caller) || !current.callers().contains(caller.toLowerCase(Locale.ROOT))) {
            throw refused("caller " + JwtVerifier.printable(email) + " is not one of " + CALLERS);
        }
        if (!Boolean.TRUE.equals(verified) && !"true".equals(verified)) {
            throw refused("the email of " + JwtVerifier.printable(email) + " is not verified");
        }
    }

    /**
     * Fetches the issuer's keys in the background while the instance starts; does nothing unless
     * {@link #checked()}.
     */
    public static void prefetchKeys() {
        if (!checked()) {
            return;
        }
        Thread.ofPlatform().daemon().name("cloudhopper-internal-keys").start(() -> {
            try {
                current().verifier().prefetch();
            } catch (RuntimeException e) {
                LOG.log(Level.FINE, "The keys of the internal callers were not fetched in advance: " + e.getMessage());
            }
        });
    }

    /**
     * @param audiences the configured addresses
     * @param aud       the {@code aud} claim
     * @return whether scheme and host of the claim match one of the addresses
     */
    static boolean audienceMatches(List<Pattern> audiences, String aud) {
        String origin = origin(aud);
        return origin != null && audiences.stream().anyMatch(p -> p.matcher(origin).matches());
    }

    static List<Pattern> audiencePatterns(String configured) {
        return Arrays.stream(configured.split(",")).map(String::trim).filter(a -> !a.isEmpty())
                .map(InternalCalls::origin).filter(Objects::nonNull)
                .map(origin -> Pattern.compile(Arrays.stream(origin.split("\\*", -1)).map(Pattern::quote)
                        .reduce((a, b) -> a + "[^./]*" + b).orElse("")))
                .toList();
    }

    /** {@code scheme://host[:port]} of an address, lower case, or {@code null} if it has none. */
    private static String origin(String address) {
        try {
            URI uri = URI.create(address.replace("*", "wildcard-placeholder"));
            if (uri.getScheme() == null || uri.getRawAuthority() == null) {
                return null;
            }
            return (uri.getScheme() + "://" + uri.getRawAuthority()).toLowerCase(Locale.ROOT)
                    .replace("wildcard-placeholder", "*");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Cached current() {
        Config config = ConfigProvider.getConfig();
        String issuer = config.getValue(ISSUER, String.class).trim();
        String audiences = config.getOptionalValue(AUDIENCES, String.class).orElse("");
        String callers = config.getOptionalValue(CALLERS, String.class).orElse("");
        List<String> settings = List.of(issuer, audiences, callers);
        Cached current = cached;
        if (current == null || !current.settings().equals(settings)) {
            List<Pattern> patterns = audiencePatterns(audiences);
            if (patterns.isEmpty()) {
                throw new IllegalStateException(ISSUER + " is set, but " + AUDIENCES + " names no address");
            }
            JwtVerifier verifier = new JwtVerifier(issuer, aud -> audienceMatches(patterns, aud),
                    new JwtVerifier.RemoteKeys(issuer, null, Clock.systemUTC()), Clock.systemUTC(), false);
            current = new Cached(settings, verifier, Arrays.stream(callers.split(",")).map(String::trim)
                    .filter(c -> !c.isEmpty()).map(c -> c.toLowerCase(Locale.ROOT)).toList());
            cached = current;
        }
        return current;
    }

    private static HttpStatusException refused(String reason) {
        LOG.log(Level.INFO, "Internal call refused: " + reason);
        return new HttpStatusException(403, "Forbidden");
    }

    static void reset() {
        cached = null;
    }
}
