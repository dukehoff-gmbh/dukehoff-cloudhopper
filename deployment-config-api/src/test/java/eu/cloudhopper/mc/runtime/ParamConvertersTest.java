package eu.cloudhopper.mc.runtime;

/*-
 * #%L
 * deployment-config-api - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ParamConvertersTest {

    @Test
    void convertsValidValuesAndBoundaries() {
        Map<String, String> q = Map.of("i", "2147483647", "l", "-9223372036854775808", "d", "1.5e3",
                "t", "TRUE", "f", "false");
        assertEquals(Integer.MAX_VALUE, ParamConverters.requireInt(q, "i"));
        assertEquals(Long.MIN_VALUE, ParamConverters.requireLong(q, "l"));
        assertEquals(1500.0, ParamConverters.requireDouble(q, "d"));
        assertTrue(ParamConverters.requireBoolean(q, "t"));
        assertFalse(ParamConverters.requireBoolean(q, "f"));
    }

    @Test
    void absentBoxedValuesAreNull() {
        assertNull(ParamConverters.toInteger(Map.of(), "i"));
        assertNull(ParamConverters.toLong(Map.of(), "l"));
        assertNull(ParamConverters.toDouble(Map.of(), "d"));
        assertNull(ParamConverters.toBoolean(Map.of(), "b"));
    }

    @Test
    void invalidValuesAre400WithoutTheValue() {
        assertBadRequest("Invalid integer parameter 'limit'", () -> ParamConverters.toInteger(Map.of("limit", "abc"), "limit"));
        assertBadRequest("Invalid integer parameter 'limit'", () -> ParamConverters.requireInt(Map.of("limit", "2147483648"), "limit"));
        assertBadRequest("Invalid long parameter 'n'", () -> ParamConverters.toLong(Map.of("n", "9223372036854775808"), "n"));
        assertBadRequest("Invalid double parameter 'x'", () -> ParamConverters.toDouble(Map.of("x", "1,5"), "x"));
        for (String value : new String[] {"yes", "1", "tru", ""}) {
            assertBadRequest("Invalid boolean parameter 'flag'", () -> ParamConverters.toBoolean(Map.of("flag", value), "flag"));
        }
    }

    @Test
    void missingPrimitivesAre400() {
        assertBadRequest("Missing parameter 'i'", () -> ParamConverters.requireInt(Map.of(), "i"));
        assertBadRequest("Missing parameter 'l'", () -> ParamConverters.requireLong(Map.of(), "l"));
        assertBadRequest("Missing parameter 'd'", () -> ParamConverters.requireDouble(Map.of(), "d"));
        assertBadRequest("Missing parameter 'b'", () -> ParamConverters.requireBoolean(Map.of(), "b"));
    }

    private static void assertBadRequest(String message, Runnable conversion) {
        HttpStatusException e = assertThrows(HttpStatusException.class, conversion::run);
        assertEquals(400, e.getStatus());
        assertEquals(message, e.getMessage());
    }

    @Test
    void anAbsentParameterGetsItsDefaultAndAPresentOneItsValue() {
        Map<String, String> q = Map.of("limit", "5", "empty", "");
        assertEquals(5, ParamConverters.requireInt(q, "limit", "20"));
        assertEquals(20, ParamConverters.requireInt(q, "other", "20"));
        assertEquals(Boolean.FALSE, ParamConverters.toBoolean(q, "other", "false"));
        assertEquals("all", ParamConverters.toString(q, "other", "all"));
        // present but empty is not absent: the empty string, invalid for numbers
        assertEquals("", ParamConverters.toString(q, "empty", "all"));
        HttpStatusException e = assertThrows(HttpStatusException.class, () -> ParamConverters.requireInt(q, "empty", "20"));
        assertEquals(400, e.getStatus());
    }

    @Test
    void theBuildChecksADefaultWithTheRulesOfTheRequest() {
        assertTrue(ParamConverters.converts("int", "20"));
        assertTrue(ParamConverters.converts("java.lang.Boolean", "TRUE"));
        assertTrue(ParamConverters.converts("java.lang.String", ""));
        assertFalse(ParamConverters.converts("int", "abc"));
        assertFalse(ParamConverters.converts("long", ""));
        assertFalse(ParamConverters.converts("boolean", "yes"));
        assertFalse(ParamConverters.converts("java.lang.Double", "1,5"));
    }
}
