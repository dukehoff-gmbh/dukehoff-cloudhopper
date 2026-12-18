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

/**
 * What a browser needs to connect to a push channel, handed out by
 * {@link PushChannel#ticket(String, java.util.Collection)}. An HTTP function returns it as JSON:
 * {@code {"url": "wss://...", "expiresAt": 1765900000}}. The browser opens
 * {@code new WebSocket(url)} before {@code expiresAt}; the URL contains the token, so it is not
 * logged or shared.
 */
public class PushTicket {

    private String url;
    private long expiresAt;

    /**
     * Creates an empty ticket, for JSON mappers.
     */
    public PushTicket() {
    }

    /**
     * Creates a ticket.
     *
     * @param url       the WebSocket URL, including the token
     * @param expiresAt when the token expires, in seconds since the epoch
     */
    public PushTicket(String url, long expiresAt) {
        this.url = url;
        this.expiresAt = expiresAt;
    }

    /**
     * The WebSocket URL ({@code wss://} or, locally, {@code ws://}), including the token.
     *
     * @return the URL
     */
    public String getUrl() {
        return url;
    }

    /**
     * @param url the WebSocket URL
     */
    public void setUrl(String url) {
        this.url = url;
    }

    /**
     * When the token expires: the browser must connect before. An open connection is not closed
     * when the token expires.
     *
     * @return seconds since the epoch
     */
    public long getExpiresAt() {
        return expiresAt;
    }

    /**
     * @param expiresAt seconds since the epoch
     */
    public void setExpiresAt(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    @Override
    public String toString() {
        // without the URL: it contains the token
        return "PushTicket[expiresAt=" + expiresAt + "]";
    }
}
