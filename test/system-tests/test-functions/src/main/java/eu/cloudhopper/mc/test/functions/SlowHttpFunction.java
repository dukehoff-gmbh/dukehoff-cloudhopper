package eu.cloudhopper.mc.test.functions;

/*-
 * #%L
 * demo - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.annotations.HttpTrigger;

/**
 * Answers only after 17 seconds: an HTTP request longer than the 15-second default of some HTTP
 * entry points, within the function's own timeout of 60 seconds.
 */
public class SlowHttpFunction {

    static final long SECONDS = 17;

    @HttpTrigger(
            description = "Answers after 17 seconds",
            operationId = "slowHttp",
            method = "GET",
            path = "/slow")
    @Function(name = "slowHttp", timeout = 60)
    public String slow() throws InterruptedException {
        Thread.sleep(SECONDS * 1000);
        return "slept " + SECONDS;
    }
}
