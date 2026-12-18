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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RequestBodiesTest {

    @Test
    void byteArrayAndStringAreRaw() {
        assertTrue(RequestBodies.isRaw(byte[].class));
        assertTrue(RequestBodies.isRaw(String.class));
        assertFalse(RequestBodies.isRaw(Map.class));
        assertFalse(RequestBodies.isRaw(Byte[].class));
    }

    @Test
    void aGenericArrayTypeOfBytesIsRaw() {
        java.lang.reflect.GenericArrayType bytes = () -> byte.class;   // as Gson's TypeToken<byte[]> gives it
        assertTrue(RequestBodies.isRaw(bytes));
        byte[] body = {1, 2};
        assertArrayEquals(body, (byte[]) RequestBodies.raw(body, bytes));
    }

    @Test
    void bytesStayUnchanged() {
        byte[] body = {0, (byte) 0xff, 13, 10};
        assertArrayEquals(body, (byte[]) RequestBodies.raw(body, byte[].class));
    }

    @Test
    void aStringIsDecodedAsUtf8() {
        assertEquals("Gr\u00fc\u00dfe\r\n", RequestBodies.raw("Gr\u00fc\u00dfe\r\n".getBytes(StandardCharsets.UTF_8), String.class));
    }

    @Test
    void anEmptyBodyIsNull() {
        assertNull(RequestBodies.raw(null, byte[].class));
        assertNull(RequestBodies.raw(new byte[0], String.class));
    }
}
