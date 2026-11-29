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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class RuntimeEnvironmentTest {

    @Test
    void onlyTheFirstInvocationIsAColdStart() {
        // the first call of the JVM may have happened in another test; afterwards it is false
        RuntimeEnvironment.nextInvocationIsColdStart();
        assertFalse(RuntimeEnvironment.nextInvocationIsColdStart());
        assertFalse(RuntimeEnvironment.nextInvocationIsColdStart());
    }

    @Test
    void anUnsetVariableIsNull() {
        assertNull(RuntimeEnvironment.get("CLOUDHOPPER_TEST_NOT_SET"));
    }

    @Test
    void theDefaultsOfAContextReadTheEnvironment() {
        HandlerContext context = new HandlerContext() {
            public String getRequestId() { return "r"; }
            public String getFunctionName() { return "f"; }
            public String getFunctionVersion() { return "1"; }
            @SuppressWarnings("deprecation") public String getInvokedFunctionArn() { return null; }
            @SuppressWarnings("deprecation") public String getLogGroupName() { return null; }
            @SuppressWarnings("deprecation") public String getLogStreamName() { return null; }
            public long getRemainingTimeInMillis() { return 0; }
            public int getMemoryLimitInMB() { return 0; }
        };
        // outside a generated deployment the variables are not set
        assertNull(context.getFunctionId());
        assertNull(context.getTarget());
        assertFalse(context.isColdStart());
    }
}
