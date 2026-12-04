package eu.cloudhopper.mc.provider.azure;

/*-
 * #%L
 * generator-azure-terraform - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.annotations.EventTrigger;
import eu.cloudhopper.mc.annotations.EventTrigger.EventTriggerAttribute;
import eu.cloudhopper.mc.annotations.HttpTrigger.HttpTriggerAttribute;
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.annotations.Function.FunctionAttribute;
import eu.cloudhopper.mc.annotations.ScheduledTrigger.ScheduleAttribute;
import eu.cloudhopper.mc.generator.generic.annotations.Template;
import eu.cloudhopper.mc.generator.generic.annotations.TemplateRegistration;
import eu.cloudhopper.mc.generator.api.GenerationPhase;
import eu.cloudhopper.mc.generator.api.annotations.GeneratorFeature;
import eu.cloudhopper.mc.generator.api.annotations.GeneratorFeatures;
import eu.cloudhopper.mc.generator.api.annotations.SupportedValues;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.ScheduledTrigger;

@GeneratorFeatures(
        generatorId = "azure-terraform",
        supportedFeatures = {
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Queue.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Queue.QueueAttribute.NAME
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.azure.publisher.StorageQueuePublisherFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-azure-publisher"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Bucket.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.ACCESS
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.azure.blobstore.AzureBlobStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-azure-blobstore"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Table.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.ACCESS
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.azure.keyvalue.AzureTableKeyValueStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-azure-keyvalue"
            ),
            @GeneratorFeature(
                    supportedAnnotation = Function.class,
                    supportedAttributes = {
                        FunctionAttribute.NAME,
                        // one function app per identity; the functions without one share the default app
                        FunctionAttribute.IDENTITY
                    }
            ),
            @GeneratorFeature(
                    supportedAnnotation = ScheduledTrigger.class,
                    supportedAttributes = {
                        ScheduleAttribute.CRON
                    }
            ),
            @GeneratorFeature(
                    supportedAnnotation = EventTrigger.class,
                    supportedAttributes = {
                        EventTriggerAttribute.SOURCE,
                        EventTriggerAttribute.NAME
                    },
                    supportedValues = @SupportedValues(
                        attribute = EventTriggerAttribute.SOURCE,
                        values = {"QUEUE", "STORAGE"}
                    )
            ),
            @GeneratorFeature(
                    supportedAnnotation = HttpTrigger.class,
                    supportedAttributes = { 
                        HttpTriggerAttribute.OPERATION_ID,
                        HttpTriggerAttribute.PATH,
                        HttpTriggerAttribute.METHOD,
                        HttpTriggerAttribute.AUTHENTICATED,
                        HttpTriggerAttribute.SCOPES,
                    }
            )
        }
)
@TemplateRegistration(
        generatorId = "azure-terraform",
        templates = {
            @Template(
                    phase = GenerationPhase.SHARED,
                    templateName = "shared.ftl",
                    description = "Generates shared resources (e.g., provider blocks, logging config)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FUNCTION,
                    templateName = "function.ftl",
                    description = "Generates the Java wrapper for the Lambda handler",
                    outputFileExtension = "java",
                    outputSubDirectory = "generated",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.API,
                    templateName = "apiIntegrationClass.ftl",
                    description = "Generates an APIFunction",
                    outputFileExtension = "java",
                    outputSubDirectory = "",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.API,
                    templateName = "output.ftl",
                    description = "Generates the URLs to call our functions",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.SCHEDULE,
                    templateName = "schedule.ftl",
                    description = "Generates a Function with @TimerTrigger",
                    outputFileExtension = "java",
                    outputSubDirectory = "",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "queueFunction.ftl",
                    description = "Generates a Function with @QueueTrigger for queue messages and blob events",
                    outputFileExtension = "java",
                    outputSubDirectory = "",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "queue.ftl",
                    description = "Generates the storage queue (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "storage.ftl",
                    description = "Generates the blob container and its Event Grid subscription (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "apps.ftl",
                    description = "Generates the function apps, one per identity (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "buckets.ftl",
                    description = "Generates the blob containers of @Bucket parameters (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "buckets.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "permissions.ftl",
                    description = "Generates the roles of the function apps on their containers, tables and queues (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "storage_permissions.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "tables.ftl",
                    description = "Generates the tables of @Table parameters (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "tables.tf",
                    javaFile = false
            ),
        }
)
public class AzureTerraformJava21TemplateRegistration {
    // This class is solely for template registration
}
