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

import eu.cloudhopper.mc.provider.springboot.push.PushHub;
import eu.cloudhopper.mc.runtime.spi.PushTokens;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Takes the messages of the functions, {@code POST /cloudhopper/push-messages/<channel>} with the
 * envelope {@code {topic, version, data}} as the body and a token for that message
 * ({@link PushTokens#issueMessage}) as the bearer token, and hands each to the connections of its
 * topic.
 */
@RestController
public class MessageController {

    private static final Logger LOG = Logger.getLogger(MessageController.class.getName());

    private final PushHub hub;
    private final byte[] key;
    private final Clock clock;

    @Autowired
    public MessageController(PushHub hub, @Value("${cloudhopper.push.key:}") String key) {
        this(hub, key, Clock.systemUTC());
    }

    MessageController(PushHub hub, String key, Clock clock) {
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("CLOUDHOPPER_PUSH_KEY is not set: the gateway needs the key it shares"
                    + " with the functions");
        }
        this.hub = hub;
        this.key = PushTokens.key(key);
        this.clock = clock;
    }

    @PostMapping("/cloudhopper/push-messages/{channel}")
    public ResponseEntity<String> send(@PathVariable("channel") String channel,
            @RequestHeader(name = "Authorization", required = false) String authorization, @RequestBody byte[] message) {
        String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7) : null;
        String topic;
        try {
            topic = PushTokens.verifyMessage(key, token, channel, message, clock.instant());
        } catch (IllegalArgumentException e) {
            LOG.info("Refused a message to channel " + channel + ": " + e.getMessage());
            return ResponseEntity.status(401).body("{\"error\":\"invalid token\"}");
        }
        int sent = hub.send(channel, topic, new String(message, StandardCharsets.UTF_8));
        return ResponseEntity.ok("{\"connections\":" + sent + "}");
    }
}
