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
import eu.cloudhopper.mc.test.tck.api.FeatureAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.Assert;

/**
 * Typed query and header parameters: valid values reach the function; an invalid number, an
 * invalid boolean and a missing primitive answer 400 with a message that names the parameter but
 * not the value.
 */
public class HttpParamCompatibilityTest implements FeatureAwareTest {

    @Override
    public void run(TestContext context) throws Exception {
        String url = context.getHttpUrl("checkParams");

        HttpClientHelper.HttpResponse ok = call(url + "?limit=2147483647&flag=TRUE&page=3",
                Map.of("X-Cloudhopper-Ratio", "0.5", "X-Cloudhopper-Mode", "exact"));
        Assert.assertEquals(200, ok.getStatusCode());
        Assert.assertEquals("\"2147483647:true:0.5:3:exact\"", ok.getBody());
        // absent: without a default null, with one the default (page = 1, mode = fast)
        ok = call(url + "?limit=-1", Map.of());
        Assert.assertEquals(200, ok.getStatusCode());
        Assert.assertEquals("\"-1:null:null:1:fast\"", ok.getBody());

        badRequest(url + "?limit=abc", Map.of(), "limit", "abc");
        badRequest(url + "?limit=2147483648", Map.of(), "limit", "2147483648");
        badRequest(url, Map.of(), "limit", null);
        badRequest(url + "?limit=1&flag=yes", Map.of(), "flag", "yes");
        badRequest(url + "?limit=1", Map.of("X-Cloudhopper-Ratio", "half"), "X-Cloudhopper-Ratio", "half");
        // present but empty is not absent: invalid for a number, also with a default
        badRequest(url + "?limit=1&page=", Map.of(), "page", null);
    }

    private static HttpClientHelper.HttpResponse call(String url, Map<String, String> headers) throws Exception {
        System.out.println("📞 Calling: " + url + " " + headers);
        HttpClientHelper.HttpResponse response = HttpClientHelper.get(new URI(url), headers);
        System.out.println("📩 Response: " + response.getStatusCode() + " " + response.getBody());
        return response;
    }

    private static void badRequest(String url, Map<String, String> headers, String parameter, String value)
            throws Exception {
        HttpClientHelper.HttpResponse response = call(url, headers);
        Assert.assertEquals(url + " " + headers, 400, response.getStatusCode());
        Assert.assertTrue("the message names the parameter: " + response.getBody(),
                response.getBody().contains("'" + parameter + "'"));
        if (value != null) {
            Assert.assertFalse("the message does not repeat the value: " + response.getBody(),
                    response.getBody().contains(value));
        }
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)),
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD,
                                HttpTrigger.HttpTriggerAttribute.PATH)));
    }
}
