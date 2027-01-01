package eu.cloudhopper.mc.generator.generic;

/*-
 * #%L
 * deployment-config-spi - a library from the "Cloudhopper" project.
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import eu.cloudhopper.mc.annotations.Extension;
import eu.cloudhopper.mc.generator.api.BucketInfo;
import eu.cloudhopper.mc.generator.api.ConfigPropertyInfo;
import eu.cloudhopper.mc.generator.api.HandlerInfo;
import eu.cloudhopper.mc.generator.api.QueueInfo;
import eu.cloudhopper.mc.generator.api.TableInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApplicationManifestTest {

    private static HandlerInfo function(String id, int memory, int minInstances, String identity) {
        return new HandlerInfo(id, memory, 30, minInstances, new Extension[0], identity, "Handler",
                "com.example.secret.Handler", "com.example.secret", "handle", "String", "String",
                "shop", "1.0", null, "target");
    }

    @Test
    void theManifestDescribesTheFunctionsSortedById() {
        ApplicationManifest manifest = new ApplicationManifest();
        HandlerInfo order = function("createOrder", 512, 0, "orders");
        order.setTables(List.of(new TableInfo("orders", "READ_WRITE", false)));
        order.setBuckets(List.of(new BucketInfo("invoices", "WRITE", true)));
        order.setPublishedQueues(List.of(new QueueInfo("order-created", false)));
        order.setConfigProperties(List.of(new ConfigPropertyInfo("smtp.host", true)));
        manifest.addHttpTrigger("createOrder", "post", "/orders");
        manifest.addFunction(order);
        manifest.addFunction(function("Cleanup", 128, 1, ""));
        manifest.addScheduledTrigger("Cleanup", "0 3 * * *", "Europe/Berlin");
        manifest.addEventTrigger("Cleanup", "QUEUE", "order-created");

        assertEquals("""
                {
                  "manifestVersion": 1,
                  "project": "com.example.shop",
                  "projectVersion": "1.4.0",
                  "frameworkVersion": "1.13.0",
                  "target": "aws-terraform",
                  "functions": [
                    {
                      "id": "cleanup",
                      "memory": 128,
                      "timeout": 30,
                      "minInstances": 1,
                      "maxInstances": 0,
                      "identity": "",
                      "triggers": [ { "type": "event", "source": "queue", "name": "order-created" }, \
                { "type": "schedule", "expression": "0 3 * * *", "timezone": "Europe/Berlin" } ],
                      "bindings": {
                        "tables": [],
                        "buckets": [],
                        "publishes": [],
                        "config": []
                      }
                    },
                    {
                      "id": "createorder",
                      "memory": 512,
                      "timeout": 30,
                      "minInstances": 0,
                      "maxInstances": 0,
                      "identity": "orders",
                      "triggers": [ { "type": "http", "method": "POST", "path": "/orders" } ],
                      "bindings": {
                        "tables": [ { "name": "orders", "access": "readwrite" } ],
                        "buckets": [ { "name": "invoices", "access": "write" } ],
                        "publishes": [ "order-created" ],
                        "config": [ { "name": "smtp.host", "required": true } ]
                      }
                    }
                  ]
                }
                """, manifest.toJson("com.example.shop", "1.4.0", "1.13.0", "aws-terraform"));
    }

    @Test
    void theManifestContainsNoClassNames() {
        ApplicationManifest manifest = new ApplicationManifest();
        manifest.addFunction(function("createOrder", 512, 0, ""));
        assertFalse(manifest.toJson("p", "1", "1", "t").contains("secret"));
    }

    @Test
    void anApplicationWithoutFunctionsHasAnEmptyList() {
        assertEquals("""
                {
                  "manifestVersion": 1,
                  "project": "p",
                  "projectVersion": "1",
                  "frameworkVersion": "1",
                  "target": "t",
                  "functions": []
                }
                """, new ApplicationManifest().toJson("p", "1", "1", "t"));
    }

    @Test
    void stringsAreEscaped() {
        assertEquals("\"a\\\"b\\\\c\\nd\\u0001\"", ApplicationManifest.string("a\"b\\c\nd\u0001"));
    }
}
