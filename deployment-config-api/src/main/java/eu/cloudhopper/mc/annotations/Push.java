package eu.cloudhopper.mc.annotations;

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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a {@link eu.cloudhopper.mc.runtime.PushChannel} parameter to a push channel: browsers
 * connect to it over WebSocket and receive the messages functions send to its topics.
 *
 * <p>A channel is named like a queue; its topics are created on use, e.g. one per game. An
 * HTTP function of the application decides who may receive which topics and hands out a
 * {@link eu.cloudhopper.mc.runtime.PushTicket}; the browser opens a WebSocket to the ticket's
 * URL. Functions with {@code @EventTrigger(source = PUSH, name = ...)} on the same channel are
 * called when a browser connects or disconnects.</p>
 *
 * <pre>{@code
 * @Function(name = "watchGame")
 * @HttpTrigger(path = "/games/{id}/watch", method = "POST", authenticated = true)
 * public PushTicket watch(@PathParam("id") String id, Claims claims,
 *                         @Push(name = "games") PushChannel<GameState> games) {
 *     return games.ticket(claims.getSubject(), "game-" + id);
 * }
 * }</pre>
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.PARAMETER)
public @interface Push {

    /**
     * Constants for the attribute names of {@link Push}, for generator feature declarations.
     */
    public static class PushAttribute {

        public static final String NAME = "name";
    }

    /**
     * The name of the channel, as in {@code @EventTrigger(source = PUSH, name = ...)}: 3 to 63
     * lowercase letters, digits and single hyphens, starting with a letter.
     *
     * @return the channel name
     */
    String name();
}
