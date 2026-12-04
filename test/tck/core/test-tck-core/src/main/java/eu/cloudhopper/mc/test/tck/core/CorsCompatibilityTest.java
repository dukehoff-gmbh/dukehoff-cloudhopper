package eu.cloudhopper.mc.test.tck.core;

/*-
 * #%L
 * test-tck-core - a library from the "Cloudhopper" project.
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

import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TckConfiguration;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.Assert;

/**
 * The deployment's CORS policy ({@code cloudhopper_cors}, allowing {@link TckConfiguration#CORS_ORIGIN}
 * with GET and POST): a browser's preflight from that origin is allowed, a request from it gets
 * its origin back, a request from another origin gets no permission.
 */
public class CorsCompatibilityTest implements CapabilityAwareTest {

    private static final String FUNCTION_NAME = "ping";

    @Override
    public void run(TestContext context) throws Exception {
        URI url = new URI(context.getHttpUrl(FUNCTION_NAME));

        HttpClientHelper.HttpResponse preflight = HttpClientHelper.send("OPTIONS", url, Map.of(
                "Origin", TckConfiguration.CORS_ORIGIN, "Access-Control-Request-Method", "GET"));
        System.out.println("🌐 Preflight: " + preflight.getStatusCode() + " " + preflight.getHeaders());
        Assert.assertTrue("preflight status " + preflight.getStatusCode(),
                preflight.getStatusCode() >= 200 && preflight.getStatusCode() < 300);
        Assert.assertEquals(TckConfiguration.CORS_ORIGIN, preflight.getHeader("Access-Control-Allow-Origin"));
        String methods = preflight.getHeader("Access-Control-Allow-Methods");
        Assert.assertTrue("allowed methods " + methods, methods != null && methods.toUpperCase(Locale.ROOT).contains("GET"));

        HttpClientHelper.HttpResponse allowed = HttpClientHelper.send("GET", url, Map.of("Origin", TckConfiguration.CORS_ORIGIN));
        Assert.assertEquals(200, allowed.getStatusCode());
        Assert.assertEquals(TckConfiguration.CORS_ORIGIN, allowed.getHeader("Access-Control-Allow-Origin"));

        HttpClientHelper.HttpResponse other = HttpClientHelper.send("GET", url, Map.of("Origin", "https://other.example"));
        Assert.assertEquals(200, other.getStatusCode());
        String origin = other.getHeader("Access-Control-Allow-Origin");
        Assert.assertTrue("no permission for another origin: " + origin, origin == null || origin.isEmpty());
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(CORS);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)),
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD, HttpTrigger.HttpTriggerAttribute.PATH)));
    }
}
