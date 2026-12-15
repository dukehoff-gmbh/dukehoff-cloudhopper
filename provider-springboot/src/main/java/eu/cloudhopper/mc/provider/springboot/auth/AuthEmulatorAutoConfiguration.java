package eu.cloudhopper.mc.provider.springboot.auth;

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

import eu.cloudhopper.mc.runtime.Authenticator;
import java.util.logging.Logger;
import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * Lets {@code cloudhopper.auth.emulator=true} take effect in the Spring Boot runtime, for local
 * runs and tests against the Firebase Auth emulator: unsigned tokens are then accepted if the
 * environment variable {@code FIREBASE_AUTH_EMULATOR_HOST} is set. The cloud runtimes never allow
 * it. Read at startup, not as a condition, so that it works the same in a native image.
 */
@AutoConfiguration
public class AuthEmulatorAutoConfiguration {

    private static final Logger LOG = Logger.getLogger(AuthEmulatorAutoConfiguration.class.getName());

    /** Allows the emulator mode and warns at startup if it is requested. */
    public AuthEmulatorAutoConfiguration() {
        Authenticator.allowEmulatorTokens();
        if (!Authenticator.emulatorRequested()) {
            return;
        }
        if (Authenticator.emulatorHostSet()) {
            LOG.warning("*** " + Authenticator.EMULATOR + "=true: UNSIGNED tokens of the Firebase Auth emulator are"
                    + " accepted on authenticated routes. For local runs and tests only, never in production. ***");
        } else {
            LOG.warning(Authenticator.EMULATOR + "=true is ignored: " + Authenticator.EMULATOR_HOST
                    + " is not set, so only signed tokens are accepted");
        }
    }
}
