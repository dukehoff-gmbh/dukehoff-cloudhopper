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

import eu.cloudhopper.mc.runtime.HttpStatusException;
import eu.cloudhopper.mc.runtime.InternalCalls;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Checks the callers of the endpoints only the platform calls ({@code /events/},
 * {@code /schedules/}, {@code /functions/}) with {@link InternalCalls}, when the deployment
 * configures {@code cloudhopper.internal.issuer} (environment variable
 * {@code CLOUDHOPPER_INTERNAL_ISSUER}); gcp-cloudrun does, as the HTTP routes and these endpoints
 * share the public address of a Cloud Run service. Without it, nothing changes.
 *
 * <p>The filter is always registered and reads the configuration per request: a native image
 * fixes the beans at build time.</p>
 */
@AutoConfiguration
public class InternalCallsAutoConfiguration {

    /** The paths of the endpoints only the platform calls. */
    static final List<String> INTERNAL_PATHS = List.of("/events/", "/schedules/", "/functions/");

    @Bean
    FilterRegistrationBean<InternalCallsFilter> cloudhopperInternalCallsFilter() {
        FilterRegistrationBean<InternalCallsFilter> registration = new FilterRegistrationBean<>(new InternalCallsFilter());
        // after CORS, before the controllers
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    SmartInitializingSingleton cloudhopperInternalCallsKeys() {
        return InternalCalls::prefetchKeys;
    }

    static boolean internal(String path) {
        return path != null && INTERNAL_PATHS.stream().anyMatch(path::startsWith);
    }

    /** Refuses internal calls without a token of an accepted caller. */
    static final class InternalCallsFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (internal(request.getRequestURI()) && InternalCalls.checked()) {
                Map<String, String> headers = new HashMap<>();
                String authorization = request.getHeader("Authorization");
                if (authorization != null) {
                    headers.put("Authorization", authorization);
                }
                try {
                    InternalCalls.check(headers);
                } catch (HttpStatusException e) {
                    e.getHeaders().forEach(response::setHeader);
                    response.sendError(e.getStatus());
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
