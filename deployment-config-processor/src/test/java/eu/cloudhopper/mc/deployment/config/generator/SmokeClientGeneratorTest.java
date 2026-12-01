/*-
 * #%L
 * deployment-config-processor - a library from the "Cloudhopper" project.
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
package eu.cloudhopper.mc.deployment.config.generator;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeClientGeneratorTest {

    private static final String SHOP = """
            package com.example.shop;
            import eu.cloudhopper.mc.annotations.*;
            import eu.cloudhopper.mc.runtime.HttpResponse;
            import eu.cloudhopper.mc.runtime.StorageEvent;
            import java.util.List;
            public class Shop {
                public record Order(String id, String item) {}
                @Function(name = "getOrder")
                @HttpTrigger(method = "GET", path = "/orders/{id}")
                public HttpResponse<Order> get(@PathParam("id") String orderId, @QueryParam("currency") String currency,
                                               @HeaderParam("X-Tenant") String tenant) {
                    return HttpResponse.ok(new Order(orderId, "book"));
                }
                @Function(name = "create-order")
                @HttpTrigger(method = "post", path = "/orders")
                public Order create(Order order) {
                    return order;
                }
                @Function(name = "listOrders")
                @HttpTrigger(method = "GET", path = "/orders")
                public List<Order> list(@QueryParam int limit) {
                    return List.of();
                }
                @Function(name = "cleanup")
                @ScheduledTrigger(cron = "0 3 * * *")
                public void cleanup() {
                }
                @Function(name = "onUpload")
                @EventTrigger(source = EventSource.STORAGE, name = "invoices")
                public void onUpload(StorageEvent event) {
                }
                @Function(name = "price")
                public Integer price(String item) {
                    return 1;
                }
            }
            """;

    @TempDir
    Path dir;

    private String generate(String... options) throws Exception {
        String[] all = new String[options.length + 2];
        all[0] = "-AtargetDir=" + dir;
        all[1] = "-AartifactId=shop-api";
        System.arraycopy(options, 0, all, 2, options.length);
        Compilation compilation = javac().withOptions((Object[]) all).withProcessors(new ServerlessFunctionProcessor())
                .compile(JavaFileObjects.forSourceString("com.example.shop.Shop", SHOP));
        assertThat(compilation).succeeded();
        try (var files = Files.walk(dir.resolve(SmokeClientGenerator.DIRECTORY))) {
            Path client = files.filter(f -> f.toString().endsWith(".java")).findFirst().orElseThrow();
            return dir.resolve(SmokeClientGenerator.DIRECTORY).relativize(client) + "\n" + Files.readString(client);
        }
    }

    @Test
    void generatesOneMethodPerFunctionWithItsParametersAndResultType() throws Exception {
        String client = generate("-AgeneratorId=knative");
        assertTrue(client.startsWith("com/example/shop/ShopApiClient.java\n"), client);
        assertTrue(client.contains("public class ShopApiClient extends SmokeClient"), client);
        assertTrue(client.contains("public static final String TARGET = \"knative\";"), client);
        assertTrue(client.contains("public SmokeResponse<Shop.Order> getOrder(String orderId, String currency, String tenant) {"), client);
        assertTrue(client.contains("pathParams.put(\"id\", orderId);"), client);
        assertTrue(client.contains("query.put(\"currency\", currency);"), client);
        assertTrue(client.contains("headers.put(\"X-Tenant\", tenant);"), client);
        assertTrue(client.contains("return call(\"getorder\", \"GET\", \"/orders/{id}\", pathParams, query, headers, false, null,"
                + " new TypeReference<Shop.Order>() {});"), client);
        assertTrue(client.contains("public SmokeResponse<Shop.Order> createOrder(Shop.Order order) {"), client);
        assertTrue(client.contains("call(\"create-order\", \"POST\", \"/orders\", pathParams, query, headers, true, order,"), client);
        assertTrue(client.contains("public SmokeResponse<List<Shop.Order>> listOrders(int limit) {"), client);
        assertTrue(client.contains("public SmokeResponse<Void> cleanup() {"), client);
        assertTrue(client.contains("requireDirectEndpoints(TARGET, \"The function cleanup\");"), client);
        assertTrue(client.contains("\"/schedules/cleanup\""), client);
        assertTrue(client.contains("public SmokeResponse<Void> onUpload(StorageEvent event) {"), client);
        assertTrue(client.contains("\"/events/onupload\", pathParams, query, headers, true, event,"), client);
        assertTrue(client.contains("public SmokeResponse<Integer> price(String item) {"), client);
        assertTrue(client.contains("\"/functions/price\""), client);
    }

    @Test
    void theGeneratedClientCompiles() throws Exception {
        generate("-AgeneratorId=knative");
        Path source = dir.resolve(SmokeClientGenerator.DIRECTORY).resolve("com/example/shop/ShopApiClient.java");
        JavaFileObject client = JavaFileObjects.forSourceString("com.example.shop.ShopApiClient", Files.readString(source));
        Compilation compilation = javac().compile(JavaFileObjects.forSourceString("com.example.shop.Shop", SHOP), client);
        assertThat(compilation).succeeded();
    }

    @Test
    void theClassNameCanBeSet() throws Exception {
        assertTrue(generate("-AsmokeClient=com.example.test.Api").startsWith("com/example/test/Api.java\n"));
    }

    @Test
    void methodNamesAreJavaNames() {
        assertEquals("getOrder", SmokeClientGenerator.methodName("get-order"));
        assertEquals("getOrder", SmokeClientGenerator.methodName("GetOrder"));
        assertEquals("callClass", SmokeClientGenerator.methodName("class"));
        assertEquals("callBaseUrl", SmokeClientGenerator.methodName("baseUrl"));
        assertEquals("call1price", SmokeClientGenerator.methodName("1price"));
    }
}
