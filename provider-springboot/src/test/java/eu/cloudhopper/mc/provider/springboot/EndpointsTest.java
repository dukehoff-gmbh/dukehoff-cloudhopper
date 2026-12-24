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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.provider.springboot.Endpoints.Mode;
import org.junit.jupiter.api.Test;

class EndpointsTest {

    @Test
    void theModeIsReadFromTheVariable() {
        assertEquals(Mode.ALL, Endpoints.mode(null));
        assertEquals(Mode.ALL, Endpoints.mode(" "));
        assertEquals(Mode.PUBLIC, Endpoints.mode("public"));
        assertEquals(Mode.INTERNAL, Endpoints.mode("INTERNAL"));
        assertThrows(IllegalStateException.class, () -> Endpoints.mode("private"));
    }

    @Test
    void allAnswersEverything() {
        assertTrue(Endpoints.answers(Mode.ALL, "/events/orders"));
        assertTrue(Endpoints.answers(Mode.ALL, "/hello"));
    }

    @Test
    void publicAnswersTheRoutesOnly() {
        assertTrue(Endpoints.answers(Mode.PUBLIC, "/hello"));
        assertTrue(Endpoints.answers(Mode.PUBLIC, "/eventsfeed"));
        assertFalse(Endpoints.answers(Mode.PUBLIC, "/events/orders"));
        assertFalse(Endpoints.answers(Mode.PUBLIC, "/schedules/report"));
        assertFalse(Endpoints.answers(Mode.PUBLIC, "/functions/hello"));
        assertFalse(Endpoints.answers(Mode.PUBLIC, "//functions/hello"));
    }

    @Test
    void internalAnswersThePlatformEndpointsOnly() {
        assertTrue(Endpoints.answers(Mode.INTERNAL, "/events/orders"));
        assertTrue(Endpoints.answers(Mode.INTERNAL, "/functions/hello"));
        assertFalse(Endpoints.answers(Mode.INTERNAL, "/hello"));
        assertFalse(Endpoints.answers(Mode.INTERNAL, "/"));
    }
}
