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
import org.junit.Assert;

/**
 * An HTTP function whose timeout allows it answers after 17 seconds through the HTTP entry point
 * of the deployment: the entry point waits as long as the function's timeout, not only for its
 * own default (e.g. 15 seconds for the backend of Google API Gateway).
 */
public class HttpLongRequestCompatibilityTest implements CapabilityAwareTest {

    private static final String FUNCTION_NAME = "slowHttp";

    @Override
    public void run(TestContext context) throws Exception {
        URI url = new URI(context.getHttpUrl(FUNCTION_NAME));
        long start = System.nanoTime();
        HttpClientHelper.HttpResponse response = HttpClientHelper.get(url);
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("📩 " + FUNCTION_NAME + " after " + millis + " ms: " + response.getStatusCode()
                + " " + response.getBody());
        Assert.assertEquals("status after " + millis + " ms: " + response.getBody(), 200, response.getStatusCode());
        Assert.assertTrue(response.getBody(), response.getBody().contains("slept 17"));
        Assert.assertTrue("answered after " + millis + " ms, before the function's 17 seconds", millis >= 17_000);
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(LONG_HTTP_REQUESTS);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD, HttpTrigger.HttpTriggerAttribute.PATH)),
                new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)));
    }
}
