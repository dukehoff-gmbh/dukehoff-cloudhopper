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

import com.fasterxml.jackson.databind.ObjectMapper;
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.Assert;

/**
 * The function {@code ping}, deployed with {@link CapabilityAwareTest#TCK_CONCURRENCY} requests
 * per instance: the platform stores that concurrency and at least one vCPU, and answers as many
 * requests at the same time.
 */
public class RequestConcurrencyCompatibilityTest implements CapabilityAwareTest {

    private static final String FUNCTION_NAME = "ping";

    @Override
    public void run(TestContext context) throws Exception {
        int concurrency = context.getDeployedConcurrency(FUNCTION_NAME);
        double cpu = context.getDeployedCpu(FUNCTION_NAME);
        System.out.println("🔀 Deployed concurrency of " + FUNCTION_NAME + ": " + concurrency + ", vCPU: " + cpu);
        Assert.assertEquals(TCK_CONCURRENCY, concurrency);
        Assert.assertTrue("vCPU " + cpu + ", Cloud Run needs at least 1 for concurrency above 1", cpu >= 1);

        URI url = URI.create(context.getHttpUrl(FUNCTION_NAME));
        ExecutorService executor = Executors.newFixedThreadPool(TCK_CONCURRENCY);
        try {
            List<Future<HttpClientHelper.HttpResponse>> responses = new ArrayList<>();
            for (int i = 0; i < TCK_CONCURRENCY; i++) {
                responses.add(executor.submit(() -> HttpClientHelper.get(url)));
            }
            ObjectMapper mapper = new ObjectMapper();
            for (Future<HttpClientHelper.HttpResponse> response : responses) {
                HttpClientHelper.HttpResponse r = response.get();
                Assert.assertEquals(r.getBody(), 200, r.getStatusCode());
                Assert.assertEquals("pong", mapper.readValue(r.getBody(), String.class));
            }
            System.out.println("🏓 " + TCK_CONCURRENCY + " parallel requests answered");
        } finally {
            executor.shutdownNow();
        }
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(REQUEST_CONCURRENCY);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD, HttpTrigger.HttpTriggerAttribute.PATH)),
                new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)));
    }
}
