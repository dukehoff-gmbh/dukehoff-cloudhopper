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

import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import eu.cloudhopper.mc.runtime.Publishers;
import eu.cloudhopper.mc.runtime.spi.PublisherFactory;
import java.time.Duration;
import java.util.List;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * Makes {@code @Queue} publishers work in the Spring Boot runtime. With Kafka
 * ({@code cloudhopper.events.broker=kafka}, or {@code cloudhopper.publisher=kafka} to only send)
 * they send to the topic of the queue. Without {@code cloudhopper.publisher}, a
 * {@link PublisherFactory} of another runtime module found through {@link ServiceLoader} is used,
 * e.g. the SQS client of {@code provider-s3-sqs}. Otherwise, and without such a factory, they
 * deliver to the consuming functions of the same service; {@code cloudhopper.publisher=in-process}
 * chooses that explicitly.
 */
@AutoConfiguration(afterName = {
        "eu.cloudhopper.mc.provider.springboot.kafka.KafkaEventDeliveryAutoConfiguration",
        "eu.cloudhopper.mc.provider.springboot.kafka.KafkaPublisherAutoConfiguration"})
public class PublisherAutoConfiguration {

    /** The property that chooses how publishers send: {@code kafka}, {@code in-process} or unset. */
    static final String PUBLISHER = "cloudhopper.publisher";

    /** With {@code kafka}, the functions consume their topics and publishers send to Kafka. */
    static final String BROKER = "cloudhopper.events.broker";

    static final String IN_PROCESS = "in-process";

    private static final java.util.logging.Logger LOG =
            java.util.logging.Logger.getLogger(PublisherAutoConfiguration.class.getName());

    @Bean
    @ConditionalOnMissingBean(PublisherFactory.class)
    PublisherFactory cloudhopperDefaultPublisherFactory(List<EventEndpoint> endpoints,
            ObjectProvider<NamedPublisherFactory> named, Environment environment) {
        // the properties are read here, at runtime, not in conditions: a native image evaluates
        // conditions at build time, without the deployment's properties
        PublisherFactory chosen = choose(publisher(environment), named.orderedStream().toList(),
                PublisherAutoConfiguration::discovered);
        if (chosen != null) {
            LOG.info("@Queue publishers: " + chosen.getClass().getSimpleName());
            return chosen;
        }
        LOG.info("@Queue publishers: in-process");
        return new InProcessPublisherFactory(endpoints,
                environment.getProperty("cloudhopper.events.in-process.max-attempts", Integer.class, 3),
                environment.getProperty("cloudhopper.events.in-process.backoff", Duration.class, Duration.ofSeconds(1)));
    }

    /**
     * The chosen publisher: {@code kafka} when the functions consume Kafka
     * ({@code cloudhopper.events.broker=kafka}), otherwise {@code cloudhopper.publisher}.
     */
    static String publisher(Environment environment) {
        if ("kafka".equals(environment.getProperty(BROKER))) {
            return "kafka";
        }
        return environment.getProperty(PUBLISHER);
    }

    /**
     * Without a chosen publisher, the factory of another runtime module found on the classpath,
     * e.g. SQS on Scaleway. A chosen one is a {@link NamedPublisherFactory} of that name, or
     * in-process: knative chooses {@code in-process} or {@code kafka}, and has
     * {@code provider-s3-sqs} on the classpath for the S3 API only.
     *
     * @param publisher  {@code kafka}, {@code in-process}, or {@code null} for none chosen
     * @param named      the factories offered under a name
     * @param discovered the factory of another runtime module, or {@code null}
     * @return the factory to use, or {@code null} to deliver in-process
     */
    static PublisherFactory choose(String publisher, List<NamedPublisherFactory> named,
            Supplier<PublisherFactory> discovered) {
        if (publisher == null || publisher.isBlank()) {
            return discovered.get();
        }
        String name = publisher.trim();
        if (IN_PROCESS.equals(name)) {
            return null;
        }
        for (NamedPublisherFactory candidate : named) {
            if (candidate.name().equals(name)) {
                return candidate.factory().get();
            }
        }
        LOG.warning(PUBLISHER + "=" + name + " is not available (for kafka: spring-kafka on the classpath); "
                + "publishers deliver in-process");
        return null;
    }

    /** The factory of another runtime module on the classpath, or {@code null}. */
    static PublisherFactory discovered() {
        for (PublisherFactory factory : ServiceLoader.load(PublisherFactory.class,
                PublisherAutoConfiguration.class.getClassLoader())) {
            if (!(factory instanceof SpringPublisherFactory)) {
                return factory;
            }
        }
        return null;
    }

    @Bean
    SmartInitializingSingleton cloudhopperPublisherRegistration(PublisherFactory factory) {
        return () -> Publishers.setFactory(factory);
    }
}
