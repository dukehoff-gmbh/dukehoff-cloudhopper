package eu.cloudhopper.mc.push.gateway;

/*-
 * #%L
 * push-gateway - a library from the "Cloudhopper" project.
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
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * The functions told about connects and disconnects: one {@link FunctionEndpoint} per channel of
 * {@code cloudhopper.push.events} ({@code CLOUDHOPPER_PUSH_EVENTS}), JSON with the URLs of the
 * functions by channel.
 */
@Configuration(proxyBeanMethods = false)
public class FunctionEvents {

    static final String EVENTS = "cloudhopper.push.events";

    /** The tokens from the metadata server; a {@code @Primary} bean replaces them, e.g. in tests. */
    @Bean
    IdTokens cloudhopperIdTokens() {
        return new MetadataIdTokens();
    }

    @Bean
    static BeanDefinitionRegistryPostProcessor cloudhopperPushFunctionEndpoints() {
        return new Registrar();
    }

    /**
     * The URLs of the functions by channel.
     *
     * @param json the value of {@code cloudhopper.push.events}, or {@code null}
     * @return the URLs; empty if there are none
     * @throws IllegalArgumentException if it is not a JSON object of string arrays
     */
    static Map<String, List<String>> urls(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return new TreeMap<>(new ObjectMapper().readValue(json, new TypeReference<Map<String, List<String>>>() {
            }));
        } catch (Exception e) {
            throw new IllegalArgumentException(EVENTS + " is not a JSON object of URL lists by channel: " + e.getMessage(), e);
        }
    }

    private static final class Registrar implements BeanDefinitionRegistryPostProcessor, EnvironmentAware {

        private Environment environment;

        @Override
        public void setEnvironment(Environment environment) {
            this.environment = environment;
        }

        @Override
        public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
            BeanFactory beans = (BeanFactory) registry;
            urls(environment.getProperty(EVENTS)).forEach((channel, urls) -> registry.registerBeanDefinition(
                    "cloudhopperPushEvents_" + channel,
                    BeanDefinitionBuilder.genericBeanDefinition(FunctionEndpoint.class,
                            () -> new FunctionEndpoint(channel, urls, beans.getBean(IdTokens.class)))
                            .getBeanDefinition()));
        }

        @Override
        public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        }
    }
}
