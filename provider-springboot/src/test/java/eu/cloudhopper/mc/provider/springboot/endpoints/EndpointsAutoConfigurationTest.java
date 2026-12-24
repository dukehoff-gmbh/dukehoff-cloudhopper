package eu.cloudhopper.mc.provider.springboot.endpoints;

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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.provider.springboot.Endpoints.Mode;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EndpointsAutoConfigurationTest {

    private static final Set<String> UNITS = Set.of("shop", "reports");

    @Test
    void withoutASplitTheIdentityIsOptional() {
        assertDoesNotThrow(() -> EndpointsAutoConfiguration.check(Mode.ALL, "springboot-http", null, UNITS));
        assertDoesNotThrow(() -> EndpointsAutoConfiguration.check(Mode.ALL, "knative", "unknown", UNITS));
    }

    @Test
    void aSplitInstanceDoesNotStartWithoutIdentity() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> EndpointsAutoConfiguration.check(Mode.INTERNAL, null, null, UNITS));
        assertTrue(e.getMessage().contains("CLOUDHOPPER_IDENTITY"), e.getMessage());
    }

    @Test
    void onCloudRunTheIdentityIsRequired() {
        assertThrows(IllegalStateException.class,
                () -> EndpointsAutoConfiguration.check(Mode.ALL, "gcp-cloudrun", null, UNITS));
    }

    @Test
    void anUnknownIdentityDoesNotStart() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> EndpointsAutoConfiguration.check(Mode.PUBLIC, "gcp-cloudrun", "shpo", UNITS));
        assertTrue(e.getMessage().contains("reports, shop") || e.getMessage().contains("shop"), e.getMessage());
        assertDoesNotThrow(() -> EndpointsAutoConfiguration.check(Mode.PUBLIC, "gcp-cloudrun", "shop", UNITS));
    }

    @Test
    void codeWithoutIdentitiesIsNotChecked() {
        assertDoesNotThrow(() -> EndpointsAutoConfiguration.check(Mode.PUBLIC, "gcp-cloudrun", "any", Set.of()));
    }
}
