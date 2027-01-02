package eu.cloudhopper.mc.test.functions;

/*-
 * #%L
 * test-functions - a library from the "Cloudhopper" project.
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

import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HeaderParam;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.QueryParam;

/**
 * Typed request parameters: a value that cannot be converted, and a missing value for a
 * primitive parameter, answer 400 before the function is called.
 */
public class ParamFunction {

    @HttpTrigger(
            summary = "Typed parameters",
            description = "Returns the converted values of a required int, an optional boolean and an optional double header.",
            operationId = "checkParams",
            path = "/params",
            method = "GET"
    )
    @Function(name = "checkParams", identity = "tck-shared")
    public String checkParams(@QueryParam("limit") int limit, @QueryParam("flag") Boolean flag,
                              @HeaderParam("X-Cloudhopper-Ratio") Double ratio,
                              @QueryParam(value = "page", defaultValue = "1") int page,
                              @HeaderParam(value = "X-Cloudhopper-Mode", defaultValue = "fast") String mode) {
        return limit + ":" + flag + ":" + ratio + ":" + page + ":" + mode;
    }
}
