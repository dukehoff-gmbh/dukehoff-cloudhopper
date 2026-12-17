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

import java.util.List;

/**
 * A browser connected to or disconnected from a push channel; the body parameter of a function
 * with {@code @EventTrigger(source = EventSource.PUSH, name = ...)}.
 *
 * <p>Connect and disconnect are reported once per connection, as far as the platform reports
 * them: a connection that breaks off without a close (network loss) is reported when the
 * platform notices, which can take minutes. The function can send to the topics, e.g. to tell
 * the other browsers of a game who is present.</p>
 */
public class PushEvent {

    /**
     * What happened.
     */
    public enum Type {
        /** The browser connected. */
        CONNECTED,
        /** The connection ended, closed by either side or broken off. */
        DISCONNECTED
    }

    private Type type;
    private String channel;
    private String connectionId;
    private String subject;
    private List<String> topics = List.of();

    /**
     * Creates an empty event, for JSON mappers.
     */
    public PushEvent() {
    }

    /**
     * Creates an event.
     *
     * @param type         what happened
     * @param channel      the channel name
     * @param connectionId the connection, unique within the channel
     * @param subject      who connected, as given to {@link PushChannel#ticket}
     * @param topics       the topics of the connection
     */
    public PushEvent(Type type, String channel, String connectionId, String subject, List<String> topics) {
        this.type = type;
        this.channel = channel;
        this.connectionId = connectionId;
        this.subject = subject;
        setTopics(topics);
    }

    /**
     * @return what happened
     */
    public Type getType() {
        return type;
    }

    /**
     * @param type what happened
     */
    public void setType(Type type) {
        this.type = type;
    }

    /**
     * @return the channel name, as in {@code @Push(name = ...)}
     */
    public String getChannel() {
        return channel;
    }

    /**
     * @param channel the channel name
     */
    public void setChannel(String channel) {
        this.channel = channel;
    }

    /**
     * The connection: the same in the connect and the disconnect event of one connection.
     *
     * @return the connection id, unique within the channel
     */
    public String getConnectionId() {
        return connectionId;
    }

    /**
     * @param connectionId the connection id
     */
    public void setConnectionId(String connectionId) {
        this.connectionId = connectionId;
    }

    /**
     * @return who connected, as given to {@link PushChannel#ticket}
     */
    public String getSubject() {
        return subject;
    }

    /**
     * @param subject who connected
     */
    public void setSubject(String subject) {
        this.subject = subject;
    }

    /**
     * @return the topics of the connection
     */
    public List<String> getTopics() {
        return topics;
    }

    /**
     * @param topics the topics of the connection
     */
    public void setTopics(List<String> topics) {
        this.topics = topics == null ? List.of() : List.copyOf(topics);
    }

    @Override
    public String toString() {
        return "PushEvent[" + type + " " + channel + "/" + connectionId + " subject=" + subject
                + " topics=" + topics + "]";
    }
}
