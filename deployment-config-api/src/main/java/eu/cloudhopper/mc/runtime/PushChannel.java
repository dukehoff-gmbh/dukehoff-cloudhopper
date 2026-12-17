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

import java.util.Arrays;
import java.util.Collection;

/**
 * Sends messages to the browsers connected to a push channel; a function receives it as a
 * parameter annotated with {@link eu.cloudhopper.mc.annotations.Push}.
 *
 * <p>Messages go to topics, never to single connections. Each browser receives the messages of
 * the topics its {@link PushTicket} names, as JSON in the envelope
 * {@code {"topic": ..., "version": ..., "data": ...}}. Delivery is best effort: a browser that is
 * not connected at the time misses the message. After a reconnect the browser loads the current
 * state over HTTP and uses {@code version} to ignore messages older than that state.</p>
 *
 * @param <T> the type of the messages' {@code data}, sent as JSON
 */
public interface PushChannel<T> {

    /**
     * The longest a topic name may be.
     */
    int MAX_TOPIC_LENGTH = 128;

    /**
     * Hands out what a browser needs to connect: a WebSocket URL with a short-lived token for the
     * given topics. Call it from an HTTP function that has checked who may receive them.
     *
     * @param subject who connects, e.g. the {@code sub} claim of the caller; passed to the
     *                connect and disconnect functions in {@link PushEvent#getSubject()}
     * @param topics  the topics the connection receives, at least one
     * @return the ticket
     * @throws IllegalArgumentException if no topic is given or a topic name is not valid
     * @throws PushException            if the channel is not available on this target
     */
    PushTicket ticket(String subject, Collection<String> topics);

    /**
     * Hands out a ticket for the given topics, see {@link #ticket(String, Collection)}.
     *
     * @param subject who connects
     * @param topics  the topics the connection receives, at least one
     * @return the ticket
     */
    default PushTicket ticket(String subject, String... topics) {
        return ticket(subject, Arrays.asList(topics));
    }

    /**
     * Sends a message to every browser connected to a topic; does nothing if none is.
     *
     * @param topic   the topic
     * @param version the version of the state the message describes, so that browsers can order
     *                messages and ignore old ones; any number that grows with the state
     * @param data    the message, sent as JSON
     * @throws IllegalArgumentException if the topic name is not valid
     * @throws PushException            if the message could not be handed to the channel
     */
    void send(String topic, long version, T data);

    /**
     * Checks a topic name: 1 to {@value #MAX_TOPIC_LENGTH} letters, digits and the characters
     * {@code . _ : -}. Implementations call it, so that every target accepts the same names.
     *
     * @param topic the topic name
     * @return the topic name
     * @throws IllegalArgumentException if the topic name is not valid
     */
    static String checkTopic(String topic) {
        if (topic == null || topic.isEmpty() || topic.length() > MAX_TOPIC_LENGTH
                || !topic.chars().allMatch(c -> c < 128 && (Character.isLetterOrDigit(c)
                        || c == '.' || c == '_' || c == ':' || c == '-'))) {
            throw new IllegalArgumentException("Topic '" + topic + "' is not valid: use 1 to " + MAX_TOPIC_LENGTH
                    + " letters, digits and the characters . _ : -");
        }
        return topic;
    }
}
