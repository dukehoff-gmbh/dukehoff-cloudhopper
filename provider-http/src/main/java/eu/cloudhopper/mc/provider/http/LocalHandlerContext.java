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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

public class LocalHandlerContext implements HandlerContext {

    /** The memory of the container in MB, set by the generated deployment where it knows it. */
    static final String MEMORY_VARIABLE = "CLOUDHOPPER_MEMORY_MB";
    /** cgroup limits from here up mean "no limit" (v1 reports about 2^63 rounded to pages). */
    private static final long NO_LIMIT = 1L << 50;
    private static final int MEMORY_LIMIT_MB = memoryLimitInMB(System.getenv(), Path.of("/sys/fs/cgroup"));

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
    public long getRemainingTimeInMillis() {
        return 0;
    }

    /**
     * The memory of the container: {@value #MEMORY_VARIABLE}, else the cgroup limit, else -1.
     * Where several functions share a container, it is the memory of the container, not the one
     * a function declares.
     */
    @Override
    public int getMemoryLimitInMB() {
        return MEMORY_LIMIT_MB;
    }

    /**
     * @param environment the environment variables
     * @param cgroup      the cgroup file system, {@code /sys/fs/cgroup}
     * @return the limit in MB, or -1 if none is known
     */
    static int memoryLimitInMB(Map<String, String> environment, Path cgroup) {
        String configured = environment.get(MEMORY_VARIABLE);
        if (configured != null && !configured.isBlank()) {
            try {
                int mb = Integer.parseInt(configured.trim());
                if (mb > 0) {
                    return mb;
                }
            } catch (NumberFormatException e) {
                // fall back to the cgroup
            }
        }
        // cgroup v2, then v1
        for (Path file : new Path[] {cgroup.resolve("memory.max"), cgroup.resolve("memory").resolve("memory.limit_in_bytes")}) {
            try {
                if (Files.isRegularFile(file)) {
                    String value = Files.readString(file).trim();
                    if (value.equals("max")) {
                        return -1;
                    }
                    long bytes = Long.parseLong(value);
                    return bytes <= 0 || bytes >= NO_LIMIT ? -1 : (int) (bytes / (1024 * 1024));
                }
            } catch (IOException | NumberFormatException e) {
                // try the next one
            }
        }
        return -1;
    }
}
