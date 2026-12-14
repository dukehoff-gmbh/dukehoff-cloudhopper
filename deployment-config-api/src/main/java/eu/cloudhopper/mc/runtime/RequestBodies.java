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

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

/**
 * Request bodies that a function receives unchanged instead of as JSON: a body parameter of type
 * {@code byte[]} gets the bytes as they were sent, one of type {@code String} the bytes decoded as
 * UTF-8. Neither is parsed, so e.g. a webhook's signature can be checked against them.
 * <p>
 * For the platform integrations; functions only declare the parameter.
 */
public final class RequestBodies {

    private RequestBodies() {
    }

    /**
     * @param type the function's body type
     * @return whether the body is passed unchanged instead of parsed as JSON
     */
    public static boolean isRaw(Type type) {
        return isByteArray(type) || type == String.class;
    }

    /** {@code byte[]}, also as the generic array type a type token may give for it. */
    private static boolean isByteArray(Type type) {
        return type == byte[].class
                || type instanceof java.lang.reflect.GenericArrayType array && array.getGenericComponentType() == byte.class;
    }

    /**
     * The body for a function whose body type {@link #isRaw(Type) is raw}.
     *
     * @param body the bytes of the request body, {@code null} for none
     * @param type {@code byte[]} or {@code String}
     * @return the bytes, or the bytes decoded as UTF-8; {@code null} for an empty or missing body,
     *         as for a JSON body
     */
    public static Object raw(byte[] body, Type type) {
        if (isByteArray(type)) {
            return body == null || body.length == 0 ? null : body;
        }
        if (type == String.class) {
            return body == null || body.length == 0 ? null : new String(body, StandardCharsets.UTF_8);
        }
        throw new IllegalArgumentException("Not a raw body type: " + type.getTypeName());
    }
}
