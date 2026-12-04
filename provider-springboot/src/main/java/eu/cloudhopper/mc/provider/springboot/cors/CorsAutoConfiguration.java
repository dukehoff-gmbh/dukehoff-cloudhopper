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

import eu.cloudhopper.mc.runtime.CorsPolicy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * CORS in the Spring Boot runtime (springboot-http, knative, scaleway-terraform): with
 * {@code cloudhopper.cors.allow-origins} (environment variable
 * {@code CLOUDHOPPER_CORS_ALLOW_ORIGINS}, set from the Helm value or Terraform variable), a filter
 * answers the browsers' preflights and adds the CORS headers of the request's origin, with the
 * same rules as on the other targets ({@link CorsPolicy}).
 */
@AutoConfiguration
public class CorsAutoConfiguration {

    @Bean
    FilterRegistrationBean<CorsPolicyFilter> cloudhopperCorsFilter(Environment environment) {
        CorsPolicy policy = CorsPolicy.from(name -> {
            String value = environment.getProperty(CorsPolicy.propertyName(name));
            return value == null || value.isBlank() ? null : value.trim();
        }).orElse(null);
        FilterRegistrationBean<CorsPolicyFilter> registration = new FilterRegistrationBean<>(new CorsPolicyFilter(policy));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** Answers preflights without calling a function and adds the CORS headers. */
    static final class CorsPolicyFilter extends OncePerRequestFilter {

        private final CorsPolicy policy;

        CorsPolicyFilter(CorsPolicy policy) {
            this.policy = policy;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (String name : Collections.list(request.getHeaderNames())) {
                headers.putIfAbsent(name, request.getHeader(name));
            }
            if (CorsPolicy.isPreflight(request.getMethod(), headers)) {
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                if (policy != null) {
                    policy.preflightHeaders(headers).forEach(response::setHeader);
                }
                return;
            }
            if (policy != null) {
                policy.responseHeaders(headers.get("Origin")).forEach(response::setHeader);
            }
            chain.doFilter(request, response);
        }
    }
}
