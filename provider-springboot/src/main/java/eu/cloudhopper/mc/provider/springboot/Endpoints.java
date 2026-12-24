package eu.cloudhopper.mc.provider.springboot;

/*-
 * #%L
 * provider-springboot - a library from the "Cloudhopper" project.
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
import java.util.Locale;

/**
 * Which endpoints an instance answers, from the environment variable {@value #VARIABLE}:
 * <ul>
 *   <li>{@code all} (the default): every endpoint, as on springboot-http and Knative;</li>
 *   <li>{@code public}: the HTTP routes only; the endpoints the platform calls
 *   ({@code /events/}, {@code /schedules/}, {@code /functions/}) answer 404. gcp-cloudrun runs
 *   the routes of an identity in a public service with this mode;</li>
 *   <li>{@code internal}: only the endpoints the platform calls; everything else answers 404.
 *   gcp-cloudrun runs them in a service that only the callers may invoke (Cloud Run IAM).</li>
 * </ul>
 * The mode is read at run time, so that one native image serves every mode.
 */
public final class Endpoints {

    /** The environment variable with the mode. */
    public static final String VARIABLE = "CLOUDHOPPER_ENDPOINTS";

    /** The modes. */
    public enum Mode {
        /** Every endpoint. */
        ALL,
        /** The HTTP routes only. */
        PUBLIC,
        /** The endpoints the platform calls only. */
        INTERNAL
    }

    /** The paths of the endpoints only the platform calls. */
    static final List<String> INTERNAL_PATHS = List.of("/events/", "/schedules/", "/functions/");

    private static final String CONFIGURED = System.getenv(VARIABLE);

    private Endpoints() {
    }

    /**
     * @return the mode of this instance
     * @throws IllegalStateException if {@value #VARIABLE} has another value
     */
    public static Mode mode() {
        return mode(CONFIGURED);
    }

    static Mode mode(String value) {
        if (value == null || value.isBlank()) {
            return Mode.ALL;
        }
        try {
            return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(VARIABLE + " must be all, public or internal, not " + value);
        }
    }

    /** @return whether this instance answers the endpoints the platform calls */
    public static boolean servesInternal() {
        return mode() != Mode.PUBLIC;
    }

    /** @return whether this instance answers the HTTP routes */
    public static boolean servesRoutes() {
        return mode() != Mode.INTERNAL;
    }

    /**
     * @param mode the mode of an instance
     * @param path the request path, without the context path
     * @return whether an instance in the mode answers the path
     */
    public static boolean answers(Mode mode, String path) {
        if (mode == Mode.ALL) {
            return true;
        }
        // as the servlet container would read it: one slash between the segments
        String normalized = path == null ? "/" : path.replaceAll("/{2,}", "/");
        boolean internal = INTERNAL_PATHS.stream().anyMatch(normalized::startsWith);
        return mode == Mode.INTERNAL ? internal : !internal;
    }
}
