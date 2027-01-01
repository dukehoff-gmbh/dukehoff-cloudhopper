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
import eu.cloudhopper.mc.test.tck.api.FeatureAwareTest;
import eu.cloudhopper.mc.test.tck.api.RequiredFeature;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.Assert;

/**
 * The generated cloudhopper-manifest.json describes the deployed functions: its target and
 * function IDs are the ones the functions report at runtime, and it holds the values of their
 * {@code @Function} annotations.
 */
public class ManifestCompatibilityTest implements FeatureAwareTest {

    private static final String MANIFEST = "cloudhopper-manifest.json";

    @Override
    public void run(TestContext context) throws Exception {
        JsonNode manifest = new ObjectMapper().readTree(findManifest().toFile());
        Assert.assertEquals("manifestVersion", 1, manifest.path("manifestVersion").asInt());
        Map<String, JsonNode> functions = new HashMap<>();
        manifest.path("functions").forEach(function -> functions.put(function.path("id").asText(), function));
        System.out.println("📄 Manifest: target " + manifest.path("target").asText() + ", "
                + functions.size() + " functions");

        // the function ID and the target the deployed function reports (see HandlerContextCompatibilityTest)
        String[] reported = String.valueOf(context.invokeFunctionDirect("context", null)).replace("\"", "")
                .split("\\|", -1);
        Assert.assertTrue("the function reported at runtime is in the manifest: " + reported[0],
                functions.containsKey(reported[0]));
        Assert.assertEquals("target", reported[1], manifest.path("target").asText());

        // the values of @Function, from the test functions
        JsonNode writer = functions.get("blobwriter");
        Assert.assertNotNull("blobwriter in the manifest", writer);
        Assert.assertEquals("memory", 256, writer.path("memory").asInt());
        Assert.assertEquals("identity", "tck-shared", writer.path("identity").asText());
        Assert.assertEquals("bucket access", "readwrite",
                writer.path("bindings").path("buckets").path(0).path("access").asText());
        Assert.assertEquals("minInstances", 1, functions.get("mininstances").path("minInstances").asInt());
        Assert.assertEquals("maxInstances", 10, functions.get("mininstances").path("maxInstances").asInt());
        Assert.assertEquals("a function without an identity has none in the manifest", "",
                functions.get("context").path("identity").asText());
    }

    /** The manifest of the generated configuration (target/deployment/&lt;target&gt;). */
    private static Path findManifest() throws IOException {
        Path deployment = Path.of(System.getProperty("user.dir"), "target", "deployment");
        try (Stream<Path> dirs = Files.list(deployment)) {
            return dirs.map(dir -> dir.resolve(MANIFEST)).filter(Files::isRegularFile).findFirst()
                    .orElseThrow(() -> new AssertionError("no " + MANIFEST + " in " + deployment));
        }
    }

    @Override
    public List<RequiredFeature> requiredFeatures() {
        return List.of(new RequiredFeature(Function.class.getName(), List.of(Function.FunctionAttribute.NAME)));
    }
}
