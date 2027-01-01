package eu.cloudhopper.mc.provider.aws;

/*-
 * #%L
 * generator-aws-terraform - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.annotations.Function;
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
        generatorId = "aws-terraform",
        supportedFeatures = {
            @GeneratorFeature(
                    supportedAnnotation = Function.class,
                    supportedAttributes = {
                        Function.FunctionAttribute.NAME,
                        Function.FunctionAttribute.MEMORY,
                        Function.FunctionAttribute.TIMEOUT,
                        Function.FunctionAttribute.MIN_INSTANCES,
                        Function.FunctionAttribute.MAX_INSTANCES,
                        Function.FunctionAttribute.IDENTITY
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
                        EventTriggerAttribute.NAME,
                        EventTriggerAttribute.CREATE
                    },
                    supportedValues = @SupportedValues(
                        attribute = EventTriggerAttribute.SOURCE,
                        values = {"QUEUE", "STORAGE", "PUSH"}
                    )
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Queue.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Queue.QueueAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Queue.QueueAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.aws.publisher.SqsPublisherFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-aws"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Push.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Push.PushAttribute.NAME
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.aws.push.AwsPushChannelFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-aws"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Bucket.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.ACCESS,
                        eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.aws.blobstore.S3BlobStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-aws"
            ),
            @GeneratorFeature(
                    supportedAnnotation = eu.cloudhopper.mc.annotations.Table.class,
                    supportedAttributes = {
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.NAME,
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.ACCESS,
                        eu.cloudhopper.mc.annotations.Table.TableAttribute.EXISTING
                    },
                    runtimeClass = "eu.cloudhopper.mc.provider.aws.keyvalue.DynamoKeyValueStoreFactory",
                    runtimeModule = "eu.cloudhopper.mc:provider-aws"
            ),
            @GeneratorFeature(
                    supportedAnnotation = HttpTrigger.class,
                    supportedAttributes = {
                        HttpTrigger.HttpTriggerAttribute.OPERATION_ID,
                        HttpTrigger.HttpTriggerAttribute.PATH,
                        HttpTrigger.HttpTriggerAttribute.METHOD,
                        HttpTrigger.HttpTriggerAttribute.AUTHENTICATED,
                        HttpTrigger.HttpTriggerAttribute.SCOPES,
                    }
            )
        }
)
@TemplateRegistration(
        generatorId = "aws-terraform",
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
                    templateName = "handler.ftl",
                    description = "Generates the Java wrapper for the Lambda handler",
                    outputFileExtension = "java",
                    outputSubDirectory = "generated",
                    javaFile = true
            ),
            @Template(
                    phase = GenerationPhase.FUNCTION,
                    templateName = "native-image.ftl",
                    description = "Generates the reachability metadata of the function for a native image (handler, bound types)",
                    outputFileExtension = "json",
                    outputSubDirectory = "META-INF/native-image/cloudhopper",
                    outputFileName = "reachability-metadata.json",
                    classOutput = true
            ),
            @Template(
                    phase = GenerationPhase.FUNCTION,
                    templateName = "function.ftl",
                    description = "Generates AWS Lambda function definition (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.IDENTITY,
                    templateName = "identity.ftl",
                    description = "Generates the execution role of an identity (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.API,
                    templateName = "integration.ftl",
                    description = "Generates route and integration for each Lambda function (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "api.ftl",
                    description = "Generates the OpenAPI definition for AWS API Gateway",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "buckets.ftl",
                    description = "Generates the buckets of @Bucket parameters and the permissions of their identities (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "tables.ftl",
                    description = "Generates the DynamoDB tables of @Table parameters and the permissions of their identities (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.FINALIZE,
                    templateName = "push.ftl",
                    description = "The WebSocket API, connection function, table and key of @Push channels (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    outputFileName = "push.tf",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.SCHEDULE,
                    templateName = "schedule.ftl",
                    description = "Generates AWS EventBridge/CloudWatch schedule rule (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "queue.ftl",
                    description = "Generates the SQS queue and its event source mapping (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "pushevent.ftl",
                    description = "The invocation target of an @EventTrigger(source = PUSH) function for the push connection function (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            ),
            @Template(
                    phase = GenerationPhase.EVENT,
                    templateName = "storage.ftl",
                    description = "Generates the S3 bucket and its event notification (Terraform)",
                    outputFileExtension = "tf",
                    outputSubDirectory = "",
                    javaFile = false
            )
        }
)
public class AwsTerraformOpenApiJava21TemplateRegistration {
    // This class is solely for template registration
}
