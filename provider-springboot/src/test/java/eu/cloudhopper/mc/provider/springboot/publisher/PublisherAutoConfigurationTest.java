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

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import eu.cloudhopper.mc.runtime.Publisher;
import eu.cloudhopper.mc.runtime.spi.PublisherFactory;
import org.junit.jupiter.api.Test;

/** How the Spring Boot runtime chooses between a discovered publisher and in-process delivery. */
class PublisherAutoConfigurationTest {

    private final PublisherFactory sqs = new PublisherFactory() {
        @Override
        public <T> Publisher<T> queue(String name, boolean existing) {
            throw new UnsupportedOperationException();
        }
    };

    @Test
    void usesTheDiscoveredFactoryByDefault() {
        assertSame(sqs, PublisherAutoConfiguration.choose(null, () -> sqs));
    }

    @Test
    void deliversInProcessWhenChosenEvenWithAFactoryOnTheClasspath() {
        assertNull(PublisherAutoConfiguration.choose("in-process", () -> sqs));
        assertNull(PublisherAutoConfiguration.choose(" in-process ", () -> sqs));
    }

    @Test
    void ignoresTheDiscoveredFactoryWhenKafkaWasChosen() {
        // a native image evaluated the Kafka condition at build time, so this bean is created anyway
        assertNull(PublisherAutoConfiguration.choose("kafka", () -> sqs));
    }

    @Test
    void usesTheDiscoveredFactoryForABlankChoice() {
        assertSame(sqs, PublisherAutoConfiguration.choose(" ", () -> sqs));
    }

    @Test
    void deliversInProcessWithoutADiscoveredFactory() {
        assertNull(PublisherAutoConfiguration.choose(null, () -> null));
    }
}
