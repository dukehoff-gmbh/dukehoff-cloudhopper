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


import java.util.Map;

/**
 * Converts the string parameters of a request (path, query, headers) into the types of the
 * function's parameters. Used by the generated handlers.
 *
 * <p>A value that cannot be converted, and a missing value for a primitive parameter, is an
 * {@link HttpStatusException} with status 400. Its message names the parameter but not the value,
 * so that header values do not appear in responses or logs. Absent values of boxed parameters
 * are {@code null}.</p>
 */
public final class ParamConverters {
    private ParamConverters() {}

    public static String toString(Map<String, String> map, String name) {
        return map.get(name);
    }

    public static Integer toInteger(Map<String, String> map, String name) {
        String raw = map.get(name);
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException ex) {
            throw invalid("integer", name);
        }
    }

    public static Long toLong(Map<String, String> map, String name) {
        String raw = map.get(name);
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException ex) {
            throw invalid("long", name);
        }
    }

    public static Double toDouble(Map<String, String> map, String name) {
        String raw = map.get(name);
        if (raw == null) {
            return null;
        }
        try {
            return Double.valueOf(raw);
        } catch (NumberFormatException ex) {
            throw invalid("double", name);
        }
    }

    /**
     * {@code true} and {@code false} in any case; any other value is invalid.
     */
    public static Boolean toBoolean(Map<String, String> map, String name) {
        String raw = map.get(name);
        if (raw == null) {
            return null;
        }
        if (raw.equalsIgnoreCase("true")) {
            return Boolean.TRUE;
        }
        if (raw.equalsIgnoreCase("false")) {
            return Boolean.FALSE;
        }
        throw invalid("boolean", name);
    }

    /** The value of an {@code int} parameter, which must be present. */
    public static int requireInt(Map<String, String> map, String name) {
        return present(toInteger(map, name), name);
    }

    /** The value of a {@code long} parameter, which must be present. */
    public static long requireLong(Map<String, String> map, String name) {
        return present(toLong(map, name), name);
    }

    /** The value of a {@code double} parameter, which must be present. */
    public static double requireDouble(Map<String, String> map, String name) {
        return present(toDouble(map, name), name);
    }

    /** The value of a {@code boolean} parameter, which must be present. */
    public static boolean requireBoolean(Map<String, String> map, String name) {
        return present(toBoolean(map, name), name);
    }

    private static <T> T present(T value, String name) {
        if (value == null) {
            throw new HttpStatusException(400, "Missing parameter '" + name + "'");
        }
        return value;
    }

    private static HttpStatusException invalid(String type, String name) {
        return new HttpStatusException(400, "Invalid " + type + " parameter '" + name + "'");
    }
}
