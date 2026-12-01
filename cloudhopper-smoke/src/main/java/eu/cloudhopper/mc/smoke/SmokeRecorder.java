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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records which test called which function, and how the tests ended, and writes it to
 * {@code target/smoke-test-results.json} (property {@code cloudhopper.smoke.results}) after every
 * test. {@code cloudhopper:smoke-report} turns it into the report.
 */
final class SmokeRecorder {

    /** Calls outside a test method, e.g. in {@code @BeforeAll}. */
    static final String OUTSIDE = "(outside a test)";

    private record Call(String function, String request, int status) {
    }

    private static final class Test {
        String result = "passed";
        String message;
        final List<Call> calls = new ArrayList<>();
    }

    private static final Map<String, Test> TESTS = new LinkedHashMap<>();
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private SmokeRecorder() {
    }

    static synchronized void started(String test) {
        CURRENT.set(test);
        TESTS.put(test, new Test());
    }

    static synchronized void finished(String test, String result, String message) {
        CURRENT.remove();
        Test t = TESTS.computeIfAbsent(test, n -> new Test());
        t.result = result;
        t.message = message;
        write();
    }

    static synchronized void record(String function, String request, int status) {
        String test = CURRENT.get();
        Test t = TESTS.computeIfAbsent(test == null ? OUTSIDE : test, n -> new Test());
        t.calls.add(new Call(function, request, status));
        if (test == null) {
            write();
        }
    }

    /** The recorded tests as JSON. */
    static synchronized ObjectNode toJson() {
        ObjectNode results = MAPPER.createObjectNode();
        String url = SmokeSettings.setting("cloudhopper.smoke.url");
        if (url != null) {
            results.put("url", url);
        }
        ArrayNode tests = results.putArray("tests");
        TESTS.forEach((name, t) -> {
            ObjectNode test = tests.addObject();
            test.put("test", name);
            test.put("result", t.result);
            if (t.message != null) {
                test.put("message", t.message);
            }
            ArrayNode calls = test.putArray("calls");
            t.calls.forEach(c -> calls.addObject().put("function", c.function()).put("request", c.request())
                    .put("status", c.status()));
        });
        return results;
    }

    static synchronized void reset() {
        TESTS.clear();
        CURRENT.remove();
    }

    private static void write() {
        String location = SmokeSettings.setting("cloudhopper.smoke.results");
        Path file = Path.of(location == null ? "target/smoke-test-results.json" : location);
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, MAPPER.writeValueAsString(toJson()) + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the smoke test results " + file, e);
        }
    }
}
