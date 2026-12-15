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

import static org.junit.jupiter.api.Assertions.assertFalse;

import eu.cloudhopper.mc.runtime.Authenticator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuthEmulatorAutoConfigurationTest {

    @AfterEach
    void clear() {
        System.clearProperty(Authenticator.EMULATOR);
    }

    @Test
    void startsAndAcceptsNoUnsignedTokensWithoutTheEmulatorHost() {
        System.setProperty(Authenticator.EMULATOR, "true");
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuthEmulatorAutoConfiguration.class))
                .run(context -> {
                    if (!Authenticator.emulatorHostSet()) {
                        assertFalse(Authenticator.emulatorTokensAccepted(), "accepted without " + Authenticator.EMULATOR_HOST);
                    }
                });
    }
}
