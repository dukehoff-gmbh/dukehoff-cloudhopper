package eu.cloudhopper.mc.provider.springboot.publisher;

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

import eu.cloudhopper.mc.runtime.spi.PublisherFactory;
import java.util.function.Supplier;

/**
 * A publisher factory that a module offers under the value of {@code cloudhopper.publisher} that
 * chooses it, e.g. {@code kafka}. It is a bean in every build and chosen at runtime: a native
 * image evaluates conditions at build time, without the deployment's properties.
 *
 * @param name    the value of {@code cloudhopper.publisher}
 * @param factory creates the factory when it is chosen, so that its dependencies, e.g. the
 *                Kafka template, are only needed then
 */
public record NamedPublisherFactory(String name, Supplier<PublisherFactory> factory) {
}
