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

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The push gateway of gcp-terraform: holds the WebSocket connections of the browsers, which Cloud
 * Functions cannot, takes the messages of the functions ({@link MessageController}) and reports
 * connects and disconnects to the functions of a channel ({@link FunctionEvents}).
 *
 * <p>The same for every application, configured by the environment the generated Terraform sets:
 * {@code CLOUDHOPPER_PUSH_KEY}, the key shared with the functions, and
 * {@code CLOUDHOPPER_PUSH_EVENTS}, the URLs of the {@code @EventTrigger(source = PUSH)} functions
 * by channel as JSON, e.g. {@code {"chat": ["https://chat-presence-123.europe-west1.run.app"]}}.</p>
 */
@SpringBootApplication
public class PushGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(PushGatewayApplication.class, args);
    }
}
