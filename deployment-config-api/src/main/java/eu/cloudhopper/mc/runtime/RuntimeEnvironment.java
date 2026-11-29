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

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The values of the instance that every {@link HandlerContext} shares: the environment variables
 * of the generated deployment and whether the instance has had an invocation. Used by the
 * providers; function code reads them through its {@link HandlerContext}.
 */
public final class RuntimeEnvironment {

    // a SnapStart snapshot is taken before the first invocation, so every restored instance
    // starts with true
    private static final AtomicBoolean FIRST_INVOCATION = new AtomicBoolean(true);

    private RuntimeEnvironment() {
    }

    /**
     * Called once per invocation by the provider when it creates the context of the function.
     *
     * @return {@code true} for the first invocation of this instance, {@code false} afterwards
     */
    public static boolean nextInvocationIsColdStart() {
        return FIRST_INVOCATION.getAndSet(false);
    }

    /**
     * @param name an environment variable
     * @return its value, or {@code null} if it is not set or blank
     */
    static String get(String name) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? null : value.trim();
    }
}
