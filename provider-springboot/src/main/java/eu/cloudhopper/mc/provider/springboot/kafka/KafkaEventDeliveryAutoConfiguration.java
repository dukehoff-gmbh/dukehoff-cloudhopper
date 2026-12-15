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

import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaOperations;

/**
 * Delivers the messages of Kafka topics to the queue-triggered functions of a Spring Boot service.
 *
 * <p>Active when {@code spring-kafka} is on the classpath (with Spring Boot 4:
 * {@code spring-boot-starter-kafka}, which brings the Kafka auto-configuration) and the property
 * {@code cloudhopper.events.broker=kafka} is set; the property is read at runtime, so that it also
 * works in a native image. Every function with
 * {@code @EventTrigger(source = QUEUE, name = "<queue>")} consumes the topic {@code <queue>}; the
 * connection comes from the usual {@code spring.kafka.*} properties.</p>
 *
 * <p>Properties:</p>
 * <ul>
 *   <li>{@code cloudhopper.events.kafka.group-id-prefix} (default {@code cloudhopper-}): every
 *       function consumes in the group {@code <prefix><function id>}, so the replicas of a service
 *       share the messages and each message reaches each function once</li>
 *   <li>{@code cloudhopper.events.kafka.max-attempts} (default 5): how often a message is
 *       delivered before it moves to the topic {@code <queue>.DLT}</li>
 *   <li>{@code cloudhopper.events.kafka.backoff} (default 1s): pause between two attempts</li>
 * </ul>
 */
// Spring Boot 4 moved the Kafka auto-configuration into spring-boot-kafka; the old name is Spring Boot 3
@AutoConfiguration(afterName = {
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
        "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"})
@ConditionalOnClass(name = "org.springframework.kafka.listener.ConcurrentMessageListenerContainer")
public class KafkaEventDeliveryAutoConfiguration {

    /** The property that makes the functions consume their queues' topics: {@code kafka}. */
    public static final String BROKER = "cloudhopper.events.broker";

    /** The value of {@link #BROKER} for Kafka. */
    public static final String BROKER_KAFKA = "kafka";

    @Bean
    KafkaEventListeners cloudhopperKafkaEventListeners(List<EventEndpoint> endpoints,
            ObjectProvider<ConsumerFactory<?, ?>> consumerFactory,
            ObjectProvider<KafkaOperations<?, ?>> kafkaOperations,
            Environment environment) {
        // decided at runtime, not with a condition: a native image evaluates conditions at build time
        boolean enabled = BROKER_KAFKA.equals(environment.getProperty(BROKER));
        if (!enabled) {
            return KafkaEventListeners.none();
        }
        return new KafkaEventListeners(endpoints, consumerFactory.getObject(), kafkaOperations.getIfAvailable(),
                environment.getProperty("cloudhopper.events.kafka.group-id-prefix", "cloudhopper-"),
                environment.getProperty("cloudhopper.events.kafka.max-attempts", Integer.class, 5),
                environment.getProperty("cloudhopper.events.kafka.backoff", Duration.class, Duration.ofSeconds(1)));
    }
}
