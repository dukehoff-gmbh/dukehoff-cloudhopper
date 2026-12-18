package eu.cloudhopper.mc.test.functions;

/*-
 * #%L
 * test-functions - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.annotations.HeaderParam;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bodies received unchanged: a {@code byte[]} body as sent, a {@code String} body as sent decoded
 * as UTF-8, neither parsed as JSON (e.g. to check a webhook's signature).
 */
public class RawBodyFunctions {

    // share an identity, so that the TCK deployment on GCP stays within the quota of service
    // accounts created per minute
    @HttpTrigger(
            summary = "Hash of the request body",
            description = "Returns the length and SHA-256 of the request body bytes and a header.",
            operationId = "hashBody",
            path = "/raw/bytes",
            method = "POST"
    )
    @Function(name = "hashBody", identity = "tck-shared")
    public Map<String, Object> hashBody(byte[] body, @HeaderParam("X-Cloudhopper-Signature") String signature)
            throws NoSuchAlgorithmException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("length", body == null ? 0 : body.length);
        result.put("sha256", body == null ? null : sha256(body));
        result.put("signature", signature);
        return result;
    }

    @HttpTrigger(
            summary = "The request body as text",
            description = "Returns the request body decoded as UTF-8, with its length and SHA-256.",
            operationId = "echoText",
            path = "/raw/text",
            method = "POST"
    )
    @Function(name = "echoText", identity = "tck-shared")
    public Map<String, Object> echoText(String body) throws NoSuchAlgorithmException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("text", body);
        result.put("sha256", body == null ? null : sha256(body.getBytes(StandardCharsets.UTF_8)));
        return result;
    }

    static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
