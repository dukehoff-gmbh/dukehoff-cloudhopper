package eu.cloudhopper.mc.provider.gcp;

/*-
 * #%L
 * generator-gcp-terraform - a library from the "Cloudhopper" project.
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
        generatorId = "gcp-terraform",
        supportedFeatures = {
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Queue.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Queue.QueueAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Queue.QueueAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.gcp.publisher.PubSubPublisherFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-gcp"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Push.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Push.PushAttribute.NAME
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.gcp.push.GatewayPushChannelFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-gcp"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Bucket.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.ACCESS,
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.gcp.blobstore.GcsBlobStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-gcp"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Table.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.ACCESS,
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.gcp.keyvalue.FirestoreKeyValueStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-gcp"
            ),
            @GeneratorFeature(
                    supportedAnnotation = Function.class,
                    supportedAttributes = {
                        FunctionAttribute.NAME,
                        FunctionAttribute.MEMORY,
                        FunctionAttribute.TIMEOUT,
                        FunctionAttribute.MIN_INSTANCES,
                        FunctionAttribute.MAX_INSTANCES,
                        FunctionAttribute.IDENTITY
                    }
            ),
            @GeneratorFeature(
                    supportedAnnotation = ScheduledTrigger.class,
                    supportedAttributes = {ScheduleAttribute.CRON, ScheduleAttribute.TIMEZONE}
            ),
            @GeneratorFeature(
                    supportedAnnotation = EventTrigger.class,
                    supportedAttributes = {
                        EventTriggerAttribute.SOURCE,
                        EventTriggerAttribute.NAME,
                        EventTriggerAttribute.CREATE
                    },
                    supportedValues = @SupportedValues(
                        attribute = EventTriggerAttribute.SOURCE,
                        values = {"QUEUE", "STORAGE", "PUSH"}
                    )
            ),
            @GeneratorFeature(
                    supportedAnnotation = HttpTrigger.class,
                    supportedAttributes = {
                        HttpTriggerAttribute.SUMMARY, 
                        HttpTriggerAttribute.DESCRIPTION, 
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
        generatorId = "gcp-terraform",
        templates = {
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "queue.ftl",
                    description = "Generates the Pub/Sub topic and the Eventarc trigger (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "storage.ftl",
                    description = "Generates the Cloud Storage bucket and the Eventarc trigger (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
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
                    templateName = "handler.ftl",
                    description = "Generates the Java wrapper for the Lambda handler",
                    outputFileExtension = "java",
                    outputSubDirectory = "generated",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.FUNCTION,
                    templateName = "function.ftl",
                    description = "Generates the terraform registration for the Lambda handler",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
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
                    templateName = "apiIntegration.ftl",
                    description = "Generates a openapi 2.0 snippet",
                    outputFileExtension = "json",
                    outputSubDirectory = "api-routes/",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.API,
                    templateName = "apiRegistration.ftl",
                    description = "Generates a terraform function registration",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.SCHEDULE,
                    templateName = "schedule.ftl",
                    description = "Generates a google_cloud_scheduler_job resource",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.IDENTITY,
                    templateName = "identity.ftl",
                    description = "Generates the service account of an identity (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "secrets.ftl",
                    description = "Grants the identities roles/secretmanager.secretAccessor on the secrets their functions read (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "secrets.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "buckets.ftl",
                    description = "Generates the buckets of @Bucket parameters and the permissions of their identities (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "buckets.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "tables.ftl",
                    description = "Generates the Firestore databases of @Table parameters and the permissions of their identities (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "tables.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "publishers.ftl",
                    description = "The topics of the @Queue publishers and roles/pubsub.publisher of their identities on them (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "publishers.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "push.ftl",
                    description = "The push gateway on Cloud Run for @Push channels, its key and permissions (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "push.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "api.ftl",
                    description = "Generates a google_api_gateway_api resource",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
        }
)
public class GcpTerraformJava21TemplateRegistration {
    // This class is solely for template registration
}
