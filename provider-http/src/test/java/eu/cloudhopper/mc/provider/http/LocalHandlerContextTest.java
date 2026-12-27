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


import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalHandlerContextTest {

    @TempDir
    Path cgroup;

    @Test
    void theVariableWins() throws IOException {
        Files.writeString(cgroup.resolve("memory.max"), "536870912\n");
        assertEquals(1024, LocalHandlerContext.memoryLimitInMB(Map.of("CLOUDHOPPER_MEMORY_MB", "1024"), cgroup));
    }

    @Test
    void cgroupV2() throws IOException {
        Files.writeString(cgroup.resolve("memory.max"), "536870912\n");
        assertEquals(512, LocalHandlerContext.memoryLimitInMB(Map.of(), cgroup));
    }

    @Test
    void cgroupV1() throws IOException {
        Files.createDirectories(cgroup.resolve("memory"));
        Files.writeString(cgroup.resolve("memory").resolve("memory.limit_in_bytes"), "268435456\n");
        assertEquals(256, LocalHandlerContext.memoryLimitInMB(Map.of(), cgroup));
    }

    @Test
    void noLimit() throws IOException {
        Files.writeString(cgroup.resolve("memory.max"), "max\n");
        assertEquals(-1, LocalHandlerContext.memoryLimitInMB(Map.of(), cgroup));
        Files.delete(cgroup.resolve("memory.max"));
        Files.createDirectories(cgroup.resolve("memory"));
        Files.writeString(cgroup.resolve("memory").resolve("memory.limit_in_bytes"), "9223372036854771712\n");
        assertEquals(-1, LocalHandlerContext.memoryLimitInMB(Map.of(), cgroup));
    }

    @Test
    void nothingKnown() {
        assertEquals(-1, LocalHandlerContext.memoryLimitInMB(Map.of("CLOUDHOPPER_MEMORY_MB", "lots"), cgroup));
    }
}
