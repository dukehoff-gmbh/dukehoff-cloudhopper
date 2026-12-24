package eu.cloudhopper.mc.runtime.spi;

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

import eu.cloudhopper.mc.runtime.EventMetadata;

import java.util.Map;

/**
 * Reads the events a platform delivers to an application in its own format, for example the
 * Pub/Sub push envelope of Eventarc; found through {@link java.util.ServiceLoader}. A decoder
 * turns such a delivery into the event data in the platform-neutral form and its metadata, so
 * that the endpoint that receives it needs to know no platform.
 */
public interface EventDeliveryDecoder {

    /**
     * Reads a delivery.
     *
     * @param body    the request body, or {@code null}
     * @param headers the request headers, names in lowercase (first value of each)
     * @return the event, or {@code null} if the delivery is not one this decoder reads
     * @throws IllegalArgumentException if the delivery is one of this decoder's but malformed
     */
    Event decode(String body, Map<String, String> headers);

    /**
     * An event in the platform-neutral form.
     *
     * @param data     the event data: for a queue the message; for a bucket
     *                 {@code {"bucket": ..., "key": ..., "size": ...}} with the bucket under its
     *                 name in the annotation; {@code null} for none
     * @param metadata the metadata of the event
     */
    record Event(String data, EventMetadata metadata) {
    }
}
