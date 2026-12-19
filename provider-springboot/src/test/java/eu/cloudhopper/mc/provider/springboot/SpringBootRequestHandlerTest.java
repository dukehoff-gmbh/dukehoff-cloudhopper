package eu.cloudhopper.mc.provider.springboot;


/*-
 * #%L
 * provider-springboot - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.runtime.CloudRequestHandler;
import eu.cloudhopper.mc.runtime.HttpStatusException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

/** What the adapter logs: unexpected errors and a 5xx with a cause, never a 4xx. */
class SpringBootRequestHandlerTest {

    private static final Logger LOGGER = Logger.getLogger(SpringBootRequestHandler.class.getName());
    private final List<LogRecord> records = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void listen() {
        LOGGER.addHandler(capture);
    }

    @AfterEach
    void stop() {
        LOGGER.removeHandler(capture);
    }

    private ResponseEntity<?> call(RuntimeException failure) {
        CloudRequestHandler<Void, Object> function = (input, path, query, context) -> {
            throw failure;
        };
        return new SpringBootRequestHandler<Void, Object>(function, "f") { }.handle(null, Map.of(), Map.of(), Map.of());
    }

    @Test
    void a4xxIsNotLogged() {
        assertEquals(404, call(new HttpStatusException(404, "no order")).getStatusCode().value());
        assertEquals(List.of(), records);
    }

    @Test
    void a5xxWithACauseIsLoggedOnce() {
        ResponseEntity<?> response = call(new HttpStatusException(503, "store unavailable",
                new IllegalStateException("db password wrong")));
        assertEquals(503, response.getStatusCode().value());
        assertFalse(String.valueOf(response.getBody()).contains("password"));
        assertEquals(1, records.size());
        assertEquals("Function answered 503: store unavailable", records.get(0).getMessage());
        assertEquals("db password wrong", records.get(0).getThrown().getCause().getMessage());
    }

    @Test
    void anUnexpectedErrorIsLoggedAsBefore() {
        assertEquals(500, call(new IllegalStateException("boom")).getStatusCode().value());
        assertEquals(1, records.size());
        assertTrue(records.get(0).getMessage().startsWith("Function failed"));
    }
}
