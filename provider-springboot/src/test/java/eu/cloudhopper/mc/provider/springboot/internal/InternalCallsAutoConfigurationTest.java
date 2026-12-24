package eu.cloudhopper.mc.provider.springboot.internal;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.cloudhopper.mc.runtime.InternalCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalCallsAutoConfigurationTest {

    private final InternalCallsAutoConfiguration.InternalCallsFilter filter = new InternalCallsAutoConfiguration.InternalCallsFilter();

    @AfterEach
    void reset() {
        System.clearProperty(InternalCalls.ISSUER);
        System.clearProperty(InternalCalls.AUDIENCES);
    }

    private MockFilterChain call(String path, MockHttpServletResponse response) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("POST", path), response, chain);
        return chain;
    }

    @Test
    void withoutTheConfigurationEveryCallPasses() throws Exception {
        assertNotNull(call("/events/f", new MockHttpServletResponse()).getRequest());
    }

    @Test
    void internalCallsNeedATokenTheRoutesDoNot() throws Exception {
        System.setProperty(InternalCalls.ISSUER, "https://accounts.google.com");
        System.setProperty(InternalCalls.AUDIENCES, "https://app-1.europe-west1.run.app");
        for (String path : new String[] {"/events/f", "/schedules/f", "/functions/f"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertNull(call(path, response).getRequest(), path);
            assertEquals(401, response.getStatus(), path);
            assertEquals("Bearer", response.getHeader("WWW-Authenticate"));
        }
        assertNotNull(call("/players/1", new MockHttpServletResponse()).getRequest());
    }

    @Test
    void onlyThePlatformsPathsAreInternal() {
        assertTrue(InternalCallsAutoConfiguration.internal("/events/f"));
        assertFalse(InternalCallsAutoConfiguration.internal("/eventsf"));
        assertFalse(InternalCallsAutoConfiguration.internal("/api/events/f"));
    }
}
