package eu.cloudhopper.mc.runtime;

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

import eu.cloudhopper.mc.runtime.spi.PushChannelFactory;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves {@code @Push} parameters of functions; called by the generated handlers.
 */
public final class PushChannels {

    private static final Map<String, PushChannel<?>> CHANNELS = new ConcurrentHashMap<>();
    private static volatile PushChannelFactory factory;

    private PushChannels() {
    }

    /**
     * The channel of the given name, created once per name and instance.
     *
     * @param <T>  the message type
     * @param name the channel name
     * @return the channel
     */
    @SuppressWarnings("unchecked")
    public static <T> PushChannel<T> channel(String name) {
        return (PushChannel<T>) CHANNELS.computeIfAbsent(name, key -> factory().channel(name));
    }

    /**
     * Replaces the factory found through {@link ServiceLoader}, e.g. by one that a framework
     * creates with its own dependency injection; {@code null} returns to the discovered one.
     *
     * @param replacement the factory to use
     */
    public static void setFactory(PushChannelFactory replacement) {
        factory = replacement;
        CHANNELS.clear();
    }

    private static PushChannelFactory factory() {
        PushChannelFactory current = factory;
        if (current == null) {
            synchronized (PushChannels.class) {
                if (factory == null) {
                    Iterator<PushChannelFactory> found = ServiceLoader.load(PushChannelFactory.class,
                            PushChannels.class.getClassLoader()).iterator();
                    factory = found.hasNext() ? found.next() : new Unsupported();
                }
                current = factory;
            }
        }
        return current;
    }

    /** No runtime module with push support on the classpath: the build already warned about it. */
    private static final class Unsupported implements PushChannelFactory {

        @Override
        public <T> PushChannel<T> channel(String name) {
            return new PushChannel<>() {
                @Override
                public PushTicket ticket(String subject, Collection<String> topics) {
                    throw fail();
                }

                @Override
                public void send(String topic, long version, T data) {
                    throw fail();
                }

                private PushException fail() {
                    return new PushException("No push implementation for channel " + name
                            + " on this target: add the runtime module of the target, or check the build warnings");
                }
            };
        }
    }
}
