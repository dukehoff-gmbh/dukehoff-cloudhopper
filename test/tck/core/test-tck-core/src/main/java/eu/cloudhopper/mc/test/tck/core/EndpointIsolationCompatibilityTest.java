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
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.Assert;

/**
 * The address of an HTTP route answers only routes, the internal address of an identity only the
 * endpoints the platform calls for its own functions, and only for accepted callers:
 * <ul>
 *   <li>the route of {@code ping} answers; {@code /functions/}, {@code /events/} and
 *   {@code /schedules/} at its address answer 404, also those of the functions of the same
 *   identity ({@code tck-shared}: {@code whoAmI}, the push event {@code pushPresence});</li>
 *   <li>the internal address of {@code plainping} answers its direct call, not the direct call
 *   of {@code ping} (another identity) and not the route of {@code ping};</li>
 *   <li>without the binding's credentials, the internal address refuses the call (401 or 403).</li>
 * </ul>
 */
public class EndpointIsolationCompatibilityTest implements CapabilityAwareTest {

    @Override
    public void run(TestContext context) throws Exception {
        // the public address: the route answers, the platform endpoints do not exist there
        URI route = new URI(context.getHttpUrl("ping"));
        HttpClientHelper.HttpResponse routeResponse = HttpClientHelper.get(route);
        Assert.assertEquals("the route: " + routeResponse.getBody(), 200, routeResponse.getStatusCode());
        String publicOrigin = origin(route);
        URI sharedRoute = new URI(context.getHttpUrl("whoAmI"));
        for (String path : List.of(publicOrigin + "/functions/ping", publicOrigin + "/events/ping",
                publicOrigin + "/schedules/ping", origin(sharedRoute) + "/functions/whoami",
                origin(sharedRoute) + "/events/pushpresence", origin(sharedRoute) + "/schedules/scheduled")) {
            HttpClientHelper.HttpResponse response = HttpClientHelper.send("POST", new URI(path), Map.of());
            System.out.println("📩 POST " + path + ": " + response.getStatusCode());
            Assert.assertEquals("POST " + path + " at the public address", 404, response.getStatusCode());
        }

        // the internal address: its own functions, for accepted callers only
        String internal = context.getInternalUrl("plainping");
        Map<String, String> auth = context.getInternalHeaders(internal);
        HttpClientHelper.HttpResponse own = HttpClientHelper.send("POST", new URI(internal + "/functions/plainping"), auth);
        Assert.assertEquals("the direct call of plainping: " + own.getBody(), 200, own.getStatusCode());
        Assert.assertTrue(own.getBody(), own.getBody().contains("pong"));

        // whoAmI has a declared identity of its own; ping, without one, may share the unit of
        // plainping on targets that run the functions without an identity together
        HttpClientHelper.HttpResponse other = HttpClientHelper.send("POST", new URI(internal + "/functions/whoami"), auth);
        Assert.assertEquals("the direct call of whoAmI (another identity) at the address of plainping", 404, other.getStatusCode());

        String pingInternal = context.getInternalUrl("ping");
        HttpClientHelper.HttpResponse routeInternally = HttpClientHelper.get(URI.create(pingInternal + route.getRawPath()),
                context.getInternalHeaders(pingInternal));
        Assert.assertEquals("the route of ping at its internal address", 404, routeInternally.getStatusCode());

        HttpClientHelper.HttpResponse anonymous = HttpClientHelper.send("POST", new URI(internal + "/functions/plainping"), Map.of());
        System.out.println("📩 without credentials: " + anonymous.getStatusCode());
        Assert.assertTrue("the internal address without credentials answered " + anonymous.getStatusCode(),
                anonymous.getStatusCode() == 401 || anonymous.getStatusCode() == 403);
    }

    private static String origin(URI uri) {
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(ENDPOINT_ISOLATION);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD, HttpTrigger.HttpTriggerAttribute.PATH)),
                new RequiredFeature(Function.class.getName(),
                        List.of(Function.FunctionAttribute.NAME, Function.FunctionAttribute.IDENTITY)));
    }
}
