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

import eu.cloudhopper.mc.runtime.EventMetadata;
import eu.cloudhopper.mc.runtime.spi.EventDeliveryDecoder;
import java.util.Map;

/**
 * A decoder for the tests: a delivery of type {@value #TYPE} carries the event data after
 * "data:" and its ID in the header {@code x-id}.
 */
public class WrappedDeliveryDecoder implements EventDeliveryDecoder {

    static final String TYPE = "test.wrapped";

    @Override
    public Event decode(String body, Map<String, String> headers) {
        if (!TYPE.equals(headers.get("ce-type"))) {
            return null;
        }
        if (body == null || !body.startsWith("data:")) {
            throw new IllegalArgumentException("not wrapped");
        }
        return new Event(body.substring(5), new EventMetadata(headers.get("x-id"), null, null, 3, Map.of("wrapped", "yes")));
    }
}
