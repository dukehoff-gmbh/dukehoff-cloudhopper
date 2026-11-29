package eu.cloudhopper.mc.provider.http;

/*-
 * #%L
 * provider-http - a library from the "Cloudhopper" project.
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

import eu.cloudhopper.mc.runtime.HandlerContext;
import java.util.UUID;

public class LocalHandlerContext implements HandlerContext {

    private final String requestId;
    private final String functionId;
    private final boolean coldStart = eu.cloudhopper.mc.runtime.RuntimeEnvironment.nextInvocationIsColdStart();

    public LocalHandlerContext() {
        this(UUID.randomUUID().toString());
    }

    public LocalHandlerContext(String requestId) {
        this(requestId, null);
    }

    /**
     * @param requestId  the ID of the request
     * @param functionId the function's ID; {@code null} reads {@code CLOUDHOPPER_FUNCTION_ID}
     */
    public LocalHandlerContext(String requestId, String functionId) {
        this.requestId = requestId;
        this.functionId = functionId;
    }

    @Override
    public String getFunctionId() {
        return functionId != null ? functionId : HandlerContext.super.getFunctionId();
    }

    /** The target from {@code CLOUDHOPPER_TARGET} (Knative, Scaleway), else {@code springboot-http}. */
    @Override
    public String getTarget() {
        String target = HandlerContext.super.getTarget();
        return target != null ? target : "springboot-http";
    }

    @Override
    public boolean isColdStart() {
        return coldStart;
    }

    @Override
    public String getRequestId() {
        return requestId;
    }

    @Override
    public String getFunctionName() {
        return "local-function";
    }

    @Override
    public String getFunctionVersion() {
        return "1.0-local";
    }

    @Override
    @Deprecated(since = "1.12")
    public String getInvokedFunctionArn() {
        return null;
    }

    @Override
    @Deprecated(since = "1.12")
    public String getLogGroupName() {
        return null;
    }

    @Override
    @Deprecated(since = "1.12")
    public String getLogStreamName() {
        return null;
    }

    @Override
    public long getRemainingTimeInMillis() {
        return 0;
    }

    @Override
    public int getMemoryLimitInMB() {
        return 256;
    }
}
