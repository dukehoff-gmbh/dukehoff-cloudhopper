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
 * Binds a method parameter to a query string parameter. The value is converted
 * from its string form to the parameter's declared type.
 *
 * <p>Usage:
 * <pre>{@code
 * public String search(@QueryParam("q") String query) { ... }
 * }</pre>
 *
 * @see HttpTrigger
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.SOURCE)
public @interface QueryParam {

    /**
     * The name of the query parameter to bind. When left blank, the method
     * parameter's own name is used.
     *
     * @return the query parameter name, or {@code ""} to use the parameter name
     */
    String value() default "";

    /**
     * The value of {@link #defaultValue()} that means "no default". Without a default, an absent
     * parameter of a primitive type is answered with 400, one of a reference type is {@code null}.
     */
    String NO_DEFAULT = "eu.cloudhopper.mc.annotations.no-default";

    /**
     * The value used when the request has no such query parameter, converted like a value of the
     * request; the build fails if it cannot be converted to the parameter's type. A parameter that
     * is present but empty ({@code ?limit=}) is not absent: it is the empty string, and invalid for
     * numbers and booleans (400).
     *
     * @return the default, or {@link #NO_DEFAULT}
     */
    String defaultValue() default NO_DEFAULT;
}
