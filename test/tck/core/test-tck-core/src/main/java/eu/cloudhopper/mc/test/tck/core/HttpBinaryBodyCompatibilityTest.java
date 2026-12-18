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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.Assert;

/** A {@code byte[]} body receives binary content ({@code application/octet-stream}) byte for byte. */
public class HttpBinaryBodyCompatibilityTest implements CapabilityAwareTest {

    @Override
    public void run(TestContext context) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        URI bytesUrl = new URI(context.getHttpUrl("hashBody"));
        System.out.println("📞 Calling: " + bytesUrl);
        byte[] binary = new byte[256];
        for (int i = 0; i < binary.length; i++) {
            binary[i] = (byte) i;
        }
        HttpClientHelper.HttpResponse response = HttpClientHelper.postBytes(bytesUrl, binary, Map.of("Content-Type", "application/octet-stream"));
        System.out.println("📩 Response to a binary body: " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals(200, response.getStatusCode());
        JsonNode result = mapper.readTree(response.getBody());
        Assert.assertEquals("binary body not received byte for byte", sha256(binary), result.get("sha256").asText());
        Assert.assertEquals(binary.length, result.get("length").asInt());
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Override
    public List<String> requiredCapabilities() {
        return List.of(BINARY_REQUEST_BODIES);
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)),
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD,
                                HttpTrigger.HttpTriggerAttribute.PATH)));
    }
}
