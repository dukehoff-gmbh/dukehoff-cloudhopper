package eu.cloudhopper.mc.deployment.config.generator;

/*-
 * #%L
 * deployment-config-generator - a library from the "Cloudhopper" project.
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
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A compilation of only some classes still sees the functions of the others (#194). */
class FunctionFragmentsTest {

    @TempDir
    Path dir;

    @Test
    void aCompilationOfSomeClassesReplaysTheFunctionsOfTheOthers() throws IOException {
        Path a = source("Alpha", """
                package com.example;
                import eu.cloudhopper.mc.annotations.*;
                public class Alpha {
                    @Function(name = "alpha")
                    @HttpTrigger(method = "GET", path = "/alpha/{id}")
                    public String get(@PathParam String id) { return id; }
                }
                """);
        Path b = source("Beta", """
                package com.example;
                import eu.cloudhopper.mc.annotations.*;
                public class Beta {
                    @Function(name = "beta", memory = 512, extensions = @Extension(name = "x.y", value = "z"))
                    @HttpTrigger(method = "GET", path = "/beta/{key}")
                    public String get(@PathParam String key, @QueryParam("q") String query) { return key + query; }

                    public static class Nested {
                        @Function(name = "gamma")
                        @ScheduledTrigger(cron = "0 * * * *")
                        public void run() { }
                    }
                }
                """);
        compile(a, b);
        String full = smokeClient();
        assertTrue(full.contains("/beta/") && full.contains("gamma"), full);

        compile(a);
        assertTrue(smokeClient().equals(full), "the functions of Beta are replayed:\n" + smokeClient());

        Files.delete(b); // its classes stay, as with a compilation that does not remove stale classes
        compile(a);
        String withoutBeta = smokeClient();
        assertTrue(withoutBeta.contains("/alpha/"), withoutBeta);
        assertFalse(withoutBeta.contains("/beta/") || withoutBeta.contains("gamma"), withoutBeta);
        try (Stream<Path> files = Files.list(dir.resolve("target").resolve(FunctionFragments.DIRECTORY))) {
            assertTrue(files.map(f -> f.getFileName().toString()).toList()
                    .equals(List.of("com.example.Alpha.properties")));
        }
    }

    @Test
    void aFunctionRemovedFromACompiledClassIsGone() throws IOException {
        String withTwo = """
                package com.example;
                import eu.cloudhopper.mc.annotations.*;
                public class Alpha {
                    @Function(name = "alpha")
                    @HttpTrigger(method = "GET", path = "/alpha")
                    public String get() { return ""; }
                    @Function(name = "delta")
                    @HttpTrigger(method = "GET", path = "/delta")
                    public String delta() { return ""; }
                }
                """;
        Path a = source("Alpha", withTwo);
        compile(a);
        assertTrue(smokeClient().contains("/delta"));
        Files.writeString(a, withTwo.replace("@Function(name = \"delta\")", "").replace("@HttpTrigger(method = \"GET\", path = \"/delta\")", ""));
        compile(a);
        assertFalse(smokeClient().contains("/delta"), smokeClient());
    }

    private Path source(String name, String content) throws IOException {
        Path file = dir.resolve("src/com/example/" + name + ".java");
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private void compile(Path... sources) throws IOException {
        Path classes = Files.createDirectories(dir.resolve("target/classes"));
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter output = new StringWriter();
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, null)) {
            boolean success = javac.getTask(output, files, null, List.of(
                    "-d", classes.toString(),
                    "-classpath", classes + File.pathSeparator + System.getProperty("java.class.path"),
                    "-AtargetDir=" + dir.resolve("target"),
                    "-AconfigOutputDir=" + dir.resolve("target/deployment")),
                    null, files.getJavaFileObjects(sources)).call();
            assertTrue(success, output.toString());
        }
    }

    private String smokeClient() throws IOException {
        try (Stream<Path> files = Files.walk(dir.resolve("target").resolve(SmokeClientGenerator.DIRECTORY))) {
            return files.filter(Files::isRegularFile).map(f -> {
                try {
                    return Files.readString(f);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).collect(Collectors.joining("\n"));
        }
    }
}
