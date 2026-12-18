package eu.cloudhopper.mc.provider.springboot.kafka;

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

import java.util.List;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;

/**
 * Classes the Kafka client creates by name from its configuration, which a native image
 * otherwise does not contain: the producer and consumer fail to start without them. Found with the
 * GraalVM tracing agent on the Kafka tests: the default metrics reporter and partition assignors,
 * and the serializers Spring Boot configures by class name; plus the other serializers of the
 * Kafka client that {@code spring.kafka.*} properties commonly name.
 */
class KafkaRuntimeHints implements RuntimeHintsRegistrar {

    /** Kafka's default {@code metric.reporters}. */
    static final String JMX_REPORTER = "org.apache.kafka.common.metrics.JmxReporter";

    static final List<String> CLASSES = List.of(JMX_REPORTER,
            "org.apache.kafka.clients.consumer.RangeAssignor",
            "org.apache.kafka.clients.consumer.CooperativeStickyAssignor",
            "org.apache.kafka.clients.consumer.StickyAssignor",
            "org.apache.kafka.clients.consumer.RoundRobinAssignor",
            "org.apache.kafka.common.serialization.StringSerializer",
            "org.apache.kafka.common.serialization.StringDeserializer",
            "org.apache.kafka.common.serialization.ByteArraySerializer",
            "org.apache.kafka.common.serialization.ByteArrayDeserializer",
            "org.apache.kafka.common.serialization.BytesSerializer",
            "org.apache.kafka.common.serialization.BytesDeserializer",
            "org.apache.kafka.common.serialization.IntegerSerializer",
            "org.apache.kafka.common.serialization.IntegerDeserializer",
            "org.apache.kafka.common.serialization.LongSerializer",
            "org.apache.kafka.common.serialization.LongDeserializer",
            "org.apache.kafka.common.serialization.UUIDSerializer",
            "org.apache.kafka.common.serialization.UUIDDeserializer");

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        CLASSES.forEach(type -> hints.reflection().registerType(TypeReference.of(type),
                MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS));
    }
}
