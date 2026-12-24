package eu.cloudhopper.mc.provider.springboot.push;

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
import eu.cloudhopper.mc.runtime.PushChannels;
import eu.cloudhopper.mc.runtime.spi.PushChannelFactory;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ServiceLoader;
import java.util.logging.Logger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Push channels ({@code @Push}) in the application: the WebSocket endpoint
 * {@value PushWebSocketHandler#PATH}{@code <channel>}, connections held in memory.
 *
 * <p>{@code cloudhopper.push.key} (Base64, at least 32 bytes) signs the tickets; without it the
 * application creates a key when it starts, and tickets are valid only for this instance until
 * it stops. {@code cloudhopper.push.url} sets the URL in the tickets. Messages reach the browsers
 * connected to this instance only.</p>
 *
 * <p>A {@link PushChannelFactory} of another runtime module on the classpath replaces the
 * connections in memory, e.g. the push gateway of {@code provider-gcp} (gcp-cloudrun).</p>
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSocket
public class PushAutoConfiguration implements WebSocketConfigurer {

    static final String KEY = "cloudhopper.push.key";
    static final String URL = "cloudhopper.push.url";

    private static final Logger LOG = Logger.getLogger(PushAutoConfiguration.class.getName());

    private final PushHub hub = new PushHub();
    private final PushWebSocketHandler handler;
    private final InMemoryPushChannelFactory factory;

    public PushAutoConfiguration(ObjectProvider<EventEndpoint> endpoints, Environment environment) {
        // read at runtime, not in conditions: a native image evaluates conditions at build time
        byte[] key = key(environment.getProperty(KEY));
        this.handler = new PushWebSocketHandler(hub, new PushEvents(() -> endpoints.orderedStream().toList()), key, Clock.systemUTC());
        this.factory = new InMemoryPushChannelFactory(hub, key, environment.getProperty(URL), Clock.systemUTC());
    }

    static byte[] key(String configured) {
        if (configured != null && !configured.isBlank()) {
            return PushTokens.key(configured);
        }
        byte[] key = new byte[PushTokens.MIN_KEY_BYTES];
        new SecureRandom().nextBytes(key);
        LOG.fine(KEY + " is not set: push tickets are signed with a key of this instance");
        return key;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // the token in the URL authorizes the connection, so pages of any origin may connect
        registry.addHandler(handler, PushWebSocketHandler.PATH + "*")
                .addInterceptors(handler)
                .setAllowedOriginPatterns("*");
    }

    @Bean(destroyMethod = "close")
    PushHub cloudhopperPushHub() {
        return hub;
    }

    @Bean
    PushChannelFactory cloudhopperPushChannelFactory() {
        PushChannelFactory discovered = discovered();
        if (discovered != null) {
            LOG.info("@Push channels: " + discovered.getClass().getSimpleName());
            return discovered;
        }
        return factory;
    }

    @Bean
    SmartInitializingSingleton cloudhopperPushChannelRegistration(PushChannelFactory cloudhopperPushChannelFactory) {
        return () -> PushChannels.setFactory(cloudhopperPushChannelFactory);
    }

    /**
     * The factory of another runtime module on the classpath, or {@code null}: e.g. the push
     * gateway of {@code provider-gcp} on Cloud Run, where instances do not share connections.
     */
    static PushChannelFactory discovered() {
        for (PushChannelFactory candidate : ServiceLoader.load(PushChannelFactory.class,
                PushAutoConfiguration.class.getClassLoader())) {
            if (!(candidate instanceof SpringPushChannelFactory)) {
                return candidate;
            }
        }
        return null;
    }
}
