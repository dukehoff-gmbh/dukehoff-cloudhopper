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
import eu.cloudhopper.mc.test.tck.api.FeatureAwareTest;
import eu.cloudhopper.mc.test.tck.api.HttpClientHelper;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.Assert;

/**
 * A {@code byte[]} body arrives byte for byte, a {@code String} body as sent decoded as UTF-8;
 * neither is parsed as JSON. Bodies with line breaks, non-ASCII characters, JSON with unusual
 * whitespace and binary content, as a webhook's signature check needs them.
 */
public class HttpRawBodyCompatibilityTest implements FeatureAwareTest {

    /** JSON as a webhook might send it: CRLF, indentation, spaces before colons, non-ASCII. */
    private static final String JSON = "{ \"id\" :  \"evt_1\",\r\n  \"name\": \"Grüße €\",\n\t\"amount\" : 1.50 }\n";

    @Override
    public void run(TestContext context) throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        URI bytesUrl = new URI(context.getHttpUrl("hashBody"));
        byte[] json = JSON.getBytes(StandardCharsets.UTF_8);
        System.out.println("📞 Calling: " + bytesUrl);
        HttpClientHelper.HttpResponse response = HttpClientHelper.postBytes(bytesUrl, json,
                Map.of("Content-Type", "application/json", "X-Cloudhopper-Signature", "t=1,v1=abc"));
        System.out.println("📩 Raw Response: " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals(200, response.getStatusCode());
        JsonNode result = mapper.readTree(response.getBody());
        Assert.assertEquals("JSON body not received byte for byte", sha256(json), result.get("sha256").asText());
        Assert.assertEquals(json.length, result.get("length").asInt());
        Assert.assertEquals("t=1,v1=abc", result.get("signature").asText());

        byte[] binary = new byte[256];
        for (int i = 0; i < binary.length; i++) {
            binary[i] = (byte) i;
        }
        response = HttpClientHelper.postBytes(bytesUrl, binary, Map.of("Content-Type", "application/octet-stream"));
        System.out.println("📩 Response to a binary body: " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals(200, response.getStatusCode());
        result = mapper.readTree(response.getBody());
        Assert.assertEquals("binary body not received byte for byte", sha256(binary), result.get("sha256").asText());
        Assert.assertEquals(binary.length, result.get("length").asInt());

        URI textUrl = new URI(context.getHttpUrl("echoText"));
        String text = "Grüße\r\nZeile 2 €\n";
        System.out.println("📞 Calling: " + textUrl);
        response = HttpClientHelper.postBytes(textUrl, text.getBytes(StandardCharsets.UTF_8),
                Map.of("Content-Type", "text/plain; charset=utf-8"));
        System.out.println("📩 Raw Response: " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals(200, response.getStatusCode());
        Assert.assertEquals(text, mapper.readTree(response.getBody()).get("text").asText());

        // a String body is the text as sent, also when it is JSON: not parsed as a JSON string
        response = HttpClientHelper.postBytes(textUrl, json, Map.of("Content-Type", "application/json"));
        System.out.println("📩 Response to a JSON body: " + response.getStatusCode() + " " + response.getBody());
        Assert.assertEquals(200, response.getStatusCode());
        result = mapper.readTree(response.getBody());
        Assert.assertEquals(JSON, result.get("text").asText());
        Assert.assertEquals(sha256(json), result.get("sha256").asText());
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)),
                new RequiredFeature(HttpTrigger.class.getName(),
                        List.of(HttpTrigger.HttpTriggerAttribute.METHOD,
                                HttpTrigger.HttpTriggerAttribute.PATH)));
    }
}
