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

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.opentest4j.TestAbortedException;

/**
 * The extension of {@link CloudhopperSmokeTest}: passes the generated client (any subclass of
 * {@link SmokeClient} with a public constructor without parameters) and records the calls and
 * the result of each test.
 */
public class SmokeExtension implements ParameterResolver, BeforeEachCallback, AfterEachCallback {

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext extension) {
        Class<?> type = parameter.getParameter().getType();
        return SmokeClient.class.isAssignableFrom(type) && !Modifier.isAbstract(type.getModifiers());
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext extension) {
        Class<?> type = parameter.getParameter().getType();
        try {
            Constructor<?> constructor = type.getConstructor();
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new ParameterResolutionException("Cannot create the client " + type.getName() + ": " + cause.getMessage(),
                    cause);
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        SmokeRecorder.started(name(context));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Throwable error = context.getExecutionException().orElse(null);
        String result = error == null ? "passed" : error instanceof TestAbortedException ? "aborted" : "failed";
        SmokeRecorder.finished(name(context), result, error == null ? null : String.valueOf(error.getMessage()));
    }

    /** The test class and method, and the display name when it is not the default (e.g. a parameterized test). */
    static String name(ExtensionContext context) {
        String method = context.getRequiredTestMethod().getName();
        String name = context.getRequiredTestClass().getSimpleName() + "." + method;
        String display = context.getDisplayName();
        boolean standard = display.equals(method) || display.startsWith(method + "(") && display.endsWith(")");
        return standard ? name : name + " [" + display + "]";
    }
}
