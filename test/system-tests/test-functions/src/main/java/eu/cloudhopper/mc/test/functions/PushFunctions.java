package eu.cloudhopper.mc.test.functions;

/*-
 * #%L
 * demo - a library from the "Cloudhopper" project.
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

import eu.cloudhopper.mc.annotations.ClaimParam;
import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.annotations.EventTrigger;
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.PathParam;
import eu.cloudhopper.mc.annotations.Push;
import eu.cloudhopper.mc.annotations.QueryParam;
import eu.cloudhopper.mc.runtime.PushChannel;
import eu.cloudhopper.mc.runtime.PushEvent;
import eu.cloudhopper.mc.runtime.PushTicket;

/**
 * Push to browsers over the channel {@code tck}: a ticket for the topic of a room, sending to a
 * room, and the connect and disconnect events, which are sent to the rooms of the connection.
 * Targets without push support ignore {@code @Push} and {@code @EventTrigger(source = PUSH)} with
 * a warning; the TCK runs the push test only where the target claims the capability.
 */
public class PushFunctions {

    @HttpTrigger(
            summary = "Push ticket for a room",
            description = "Hands out a WebSocket URL for the topic room-{room}, for the caller's subject.",
            operationId = "pushWatch",
            path = "/push/rooms/{room}/watch",
            method = "POST",
            authenticated = true,
            scopes = {"tck:read"}
    )
    @Function(name = "pushWatch", identity = "tck-shared")
    public PushTicket watch(@PathParam("room") String room, @ClaimParam("sub") String subject,
            @Push(name = "tck") PushChannel<PushNote> push) {
        return push.ticket(subject, "room-" + room);
    }

    @HttpTrigger(
            summary = "Send to a room",
            description = "Sends the note to the browsers connected to the topic room-{room}.",
            operationId = "pushSend",
            path = "/push/rooms/{room}/send",
            method = "POST"
    )
    @Function(name = "pushSend", identity = "tck-shared")
    public String send(@PathParam("room") String room, @QueryParam("version") Long version, PushNote note,
            @Push(name = "tck") PushChannel<PushNote> push) {
        push.send("room-" + room, version == null ? 0 : version, note);
        return "sent";
    }

    @Function(name = "pushPresence", identity = "tck-shared")
    @EventTrigger(source = EventSource.PUSH, name = "tck")
    public void presence(PushEvent event, @Push(name = "tck") PushChannel<PushNote> push) {
        for (String topic : event.getTopics()) {
            push.send(topic, 0, new PushNote(event.getType() + ":" + event.getSubject()));
        }
    }
}
