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

import eu.cloudhopper.mc.provider.springboot.Endpoints;
import eu.cloudhopper.mc.provider.springboot.EventEndpoint;
import eu.cloudhopper.mc.provider.springboot.Identities;
import eu.cloudhopper.mc.provider.springboot.SpringBootRequestHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers only the endpoints of the instance's {@link Endpoints mode} and checks the identity at
 * start: where an identity is required (a mode other than {@code all}, or the target
 * gcp-cloudrun), the application does not start without {@value Identities#VARIABLE} or with an
 * identity none of its functions has. Without these settings nothing changes.
 *
 * <p>The filter is always registered and reads the mode at run time: a native image fixes the
 * beans at build time.</p>
 */
@AutoConfiguration
public class EndpointsAutoConfiguration {

    @Bean
    FilterRegistrationBean<EndpointsFilter> cloudhopperEndpointsFilter() {
        FilterRegistrationBean<EndpointsFilter> registration = new FilterRegistrationBean<>(new EndpointsFilter());
        // after CORS, before the controllers
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    SmartInitializingSingleton cloudhopperIdentityCheck(ListableBeanFactory beans) {
        return () -> {
            Endpoints.Mode mode = Endpoints.mode();
            check(mode, System.getenv("CLOUDHOPPER_TARGET"), System.getenv(Identities.VARIABLE), identities(beans));
        };
    }

    /** The identities of the generated endpoints; empty for code generated before they had one. */
    static Set<String> identities(ListableBeanFactory beans) {
        Set<String> identities = new TreeSet<>();
        Stream.concat(beans.getBeansOfType(SpringBootRequestHandler.class, false, false).values().stream()
                                .map(SpringBootRequestHandler::identity),
                        beans.getBeansOfType(EventEndpoint.class, false, false).values().stream().map(EventEndpoint::identity))
                .filter(Objects::nonNull)
                .forEach(identities::add);
        return identities;
    }

    /**
     * @throws IllegalStateException if the identity is required and missing, or none of the
     *                               functions has it
     */
    static void check(Endpoints.Mode mode, String target, String identity, Set<String> identities) {
        boolean required = mode != Endpoints.Mode.ALL || "gcp-cloudrun".equals(target);
        if (!required) {
            return;
        }
        if (identity == null) {
            throw new IllegalStateException(Identities.VARIABLE + " is not set: an instance with "
                    + Endpoints.VARIABLE + "=" + mode.name().toLowerCase(java.util.Locale.ROOT)
                    + (target != null ? " on " + target : "") + " serves the functions of one identity");
        }
        if (!identities.isEmpty() && !identities.contains(identity)) {
            throw new IllegalStateException(Identities.VARIABLE + "=" + identity
                    + " is none of the identities of the functions: " + String.join(", ", identities));
        }
    }

    /** Answers 404 for the paths the instance's mode does not serve. */
    static final class EndpointsFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (!Endpoints.answers(Endpoints.mode(), path)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            chain.doFilter(request, response);
        }
    }
}
