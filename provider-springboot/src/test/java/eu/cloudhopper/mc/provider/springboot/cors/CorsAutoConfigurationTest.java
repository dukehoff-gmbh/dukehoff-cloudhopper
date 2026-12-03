package eu.cloudhopper.mc.provider.springboot.cors;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.cloudhopper.mc.runtime.CorsPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorsAutoConfigurationTest {

    private final CorsAutoConfiguration.CorsPolicyFilter filter = new CorsAutoConfiguration.CorsPolicyFilter(
            new CorsPolicy(List.of("https://app.example"), List.of(), List.of(), List.of("Location"), 600, false));

    @Test
    void aPreflightIsAnsweredWithoutTheController() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/players");
        request.addHeader("Origin", "https://app.example");
        request.addHeader("Access-Control-Request-Method", "PUT");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(204, response.getStatus());
        assertEquals("https://app.example", response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("PUT", response.getHeader("Access-Control-Allow-Methods"));
        assertEquals("600", response.getHeader("Access-Control-Max-Age"));
        assertNull(chain.getRequest(), "the request does not reach the controllers");
    }

    @Test
    void aRequestGetsTheHeadersOfAnAllowedOrigin() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/players");
        request.addHeader("Origin", "https://app.example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals("https://app.example", response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("Location", response.getHeader("Access-Control-Expose-Headers"));
        assertNotNull(chain.getRequest());

        MockHttpServletRequest other = new MockHttpServletRequest("GET", "/players");
        other.addHeader("Origin", "https://evil.example");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        filter.doFilter(other, otherResponse, new MockFilterChain());
        assertNull(otherResponse.getHeader("Access-Control-Allow-Origin"));
    }
}
