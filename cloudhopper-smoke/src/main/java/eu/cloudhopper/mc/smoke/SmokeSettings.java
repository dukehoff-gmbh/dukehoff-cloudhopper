/*-
 * #%L
 * cloudhopper-smoke - a library from the "Cloudhopper" project.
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
package eu.cloudhopper.mc.smoke;

import java.time.Duration;

/**
 * The settings of the smoke tests, from system properties or environment variables:
 * <ul>
 *   <li>{@code cloudhopper.smoke.url} / {@code CLOUDHOPPER_SMOKE_URL}: the base URL of the application</li>
 *   <li>{@code cloudhopper.smoke.url.<function ID>} / {@code CLOUDHOPPER_SMOKE_URL_<FUNCTION_ID>}: the base URL
 *       of one function, where functions have URLs of their own</li>
 *   <li>{@code cloudhopper.smoke.timeout} / {@code CLOUDHOPPER_SMOKE_TIMEOUT}: the timeout of a request, in
 *       seconds (60)</li>
 *   <li>{@code cloudhopper.smoke.wait} / {@code CLOUDHOPPER_SMOKE_WAIT}: how long the first request retries a
 *       refused connection, for an application that is still starting, in seconds (60)</li>
 * </ul>
 */
record SmokeSettings(String rawUrl, Duration timeout, Duration startWait) {

    static SmokeSettings fromEnvironment() {
        return new SmokeSettings(setting("cloudhopper.smoke.url"),
                Duration.ofSeconds(seconds("cloudhopper.smoke.timeout", 60)),
                Duration.ofSeconds(seconds("cloudhopper.smoke.wait", 60)));
    }

    SmokeSettings withUrl(String url) {
        return new SmokeSettings(url, timeout, startWait);
    }

    /** The base URL; fails with a hint when it is not set. */
    String url() {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalStateException("No base URL for the smoke tests: set -Dcloudhopper.smoke.url=<URL of the"
                    + " deployed application> (or the environment variable CLOUDHOPPER_SMOKE_URL)");
        }
        return rawUrl;
    }

    /** A system property, else the environment variable of the same name (upper case, '_' for '.' and '-'). */
    static String setting(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            value = System.getenv(property.toUpperCase(java.util.Locale.ROOT).replace('.', '_').replace('-', '_'));
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static long seconds(String property, long defaultValue) {
        String value = setting(property);
        try {
            return value == null ? defaultValue : Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalStateException(property + " must be a number of seconds: " + value, e);
        }
    }
}
