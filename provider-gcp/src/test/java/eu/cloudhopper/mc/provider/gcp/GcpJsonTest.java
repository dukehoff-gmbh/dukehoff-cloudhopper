package eu.cloudhopper.mc.provider.gcp;

/*-
 * #%L
 * provider-gcp - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.reflect.TypeToken;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Bodies and replies are JSON as on the other targets (Jackson), not as Gson writes them. */
class GcpJsonTest {

    public record Item(String name, String note, double price) {
    }

    @Test
    void nullComponentsAreWritten() {
        assertEquals("{\"name\":\"a\",\"note\":null,\"price\":2.0}",
                GcpCloudFunctionRequestHandler.json(new Item("a", null, 2)));
    }

    @Test
    void genericBodiesAreRead() {
        List<Item> items = GcpCloudFunctionRequestHandler.parse("[{\"name\":\"a\",\"price\":1.5}]",
                new TypeToken<List<Item>>() { }.getType());
        assertEquals(List.of(new Item("a", null, 1.5)), items);
    }

    @Test
    void unknownPropertiesAreIgnored() {
        assertEquals(new Item("a", null, 0), GcpCloudFunctionRequestHandler.parse("{\"name\":\"a\",\"extra\":1}",
                Item.class));
    }

    @Test
    void anEmptyBodyIsNull() {
        assertNull(GcpCloudFunctionRequestHandler.parse("", Item.class));
        assertNull(GcpCloudFunctionRequestHandler.parse(" ", Item.class));
    }

    @Test
    void anInvalidBodyIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> GcpCloudFunctionRequestHandler.parse("{", Item.class));
    }
}
