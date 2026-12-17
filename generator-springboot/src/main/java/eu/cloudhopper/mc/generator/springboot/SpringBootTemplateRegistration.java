package eu.cloudhopper.mc.generator.springboot;

/*-
 * #%L
 * generator-springboot - a library from the "Cloudhopper" project.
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
import eu.cloudhopper.mc.generator.api.GenerationPhase;
import eu.cloudhopper.mc.generator.api.annotations.GeneratorFeature;
import eu.cloudhopper.mc.generator.api.annotations.GeneratorFeatures;
import eu.cloudhopper.mc.generator.api.annotations.SupportedValues;
import eu.cloudhopper.mc.generator.generic.annotations.Template;
import eu.cloudhopper.mc.generator.generic.annotations.TemplateRegistration;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.ScheduledTrigger;
import eu.cloudhopper.mc.annotations.ScheduledTrigger.ScheduleAttribute;

@GeneratorFeatures(
    generatorId = "springboot-http",
    supportedFeatures = {
        @GeneratorFeature(
            supportedAnnotation = eu.cloudhopper.mc.annotations.Queue.class,
            supportedAttributes = {
                eu.cloudhopper.mc.annotations.Queue.QueueAttribute.NAME,
                eu.cloudhopper.mc.annotations.Queue.QueueAttribute.EXISTING
            },
            runtimeClass = "eu.cloudhopper.mc.provider.springboot.publisher.SpringPublisherFactory",
            runtimeModule = "eu.cloudhopper.mc:provider-springboot"
        ),
        @GeneratorFeature(
            supportedAnnotation = eu.cloudhopper.mc.annotations.Push.class,
            supportedAttributes = {
                eu.cloudhopper.mc.annotations.Push.PushAttribute.NAME
            },
            runtimeClass = "eu.cloudhopper.mc.provider.springboot.push.SpringPushChannelFactory",
            runtimeModule = "eu.cloudhopper.mc:provider-springboot"
        ),
        @GeneratorFeature(
            supportedAnnotation = eu.cloudhopper.mc.annotations.Bucket.class,
            supportedAttributes = {
                eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.NAME,
                eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.ACCESS,
                eu.cloudhopper.mc.annotations.Bucket.BucketAttribute.EXISTING
            },
            runtimeClass = "eu.cloudhopper.mc.provider.springboot.blobstore.SpringBlobStoreFactory",
            runtimeModule = "eu.cloudhopper.mc:provider-springboot"
        ),
        @GeneratorFeature(
            supportedAnnotation = eu.cloudhopper.mc.annotations.Table.class,
            supportedAttributes = {
                eu.cloudhopper.mc.annotations.Table.TableAttribute.NAME,
                eu.cloudhopper.mc.annotations.Table.TableAttribute.ACCESS,
                eu.cloudhopper.mc.annotations.Table.TableAttribute.EXISTING
            },
            runtimeClass = "eu.cloudhopper.mc.provider.springboot.keyvalue.SpringKeyValueStoreFactory",
            runtimeModule = "eu.cloudhopper.mc:provider-springboot"
        ),
        @GeneratorFeature(
            supportedAnnotation = Function.class,
            supportedAttributes = {
                FunctionAttribute.NAME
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
                values = {"QUEUE", "STORAGE", "PUSH"}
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
        ),
        @GeneratorFeature(
            supportedAnnotation = ScheduledTrigger.class,
            supportedAttributes = {
                ScheduleAttribute.CRON,
                ScheduleAttribute.TIMEZONE
            }
        )
    }
)
@TemplateRegistration(
    generatorId = "springboot-http",
    templates = {
        @Template(
            phase = GenerationPhase.API,
            templateName = "handler.ftl",
            description = "Generates Spring Boot REST controller for API functions",
            outputFileExtension = "java",
            outputSubDirectory = "generated",
            javaFile = true
        ),
        @Template(
            phase = GenerationPhase.FUNCTION,
            templateName = "function.ftl",
            description = "Generates the direct invocation endpoint GET/POST /functions/<function> for every function",
            outputFileExtension = "java",
            outputSubDirectory = "generated",
            javaFile = true
        ),
        @Template(
            phase = GenerationPhase.EVENT,
            templateName = "eventRoute.ftl",
            description = "Records the event endpoint of an event-triggered function (properties)",
            outputFileExtension = "properties",
            outputSubDirectory = "",
            javaFile = false
        ),
        @Template(
            phase = GenerationPhase.EVENT,
            templateName = "event.ftl",
            description = "Generates the Spring Boot endpoint POST /events/<function> for event-triggered functions",
            outputFileExtension = "java",
            outputSubDirectory = "generated",
            javaFile = true
        ),
        @Template(
            phase = GenerationPhase.SCHEDULE,
            templateName = "schedule.ftl",
            description = "Generates the trigger endpoint POST /schedules/<function> for scheduled functions",
            outputFileExtension = "java",
            outputSubDirectory = "generated",
            javaFile = true
        ),
        @Template(
            phase = GenerationPhase.SCHEDULE,
            templateName = "scheduleJob.ftl",
            description = "Generates the in-process @Scheduled job for scheduled functions",
            outputFileExtension = "java",
            outputSubDirectory = "generated",
            javaFile = true
        ),
        @Template(
            phase = GenerationPhase.FUNCTION,
            templateName = "native-image.ftl",
            description = "Generates the reachability metadata of the function for a native image (bound types)",
            outputFileExtension = "json",
            outputSubDirectory = "META-INF/native-image/cloudhopper",
            outputFileName = "reachability-metadata.json",
            classOutput = true
        ),
        @Template(
            phase = GenerationPhase.SHARED,
            templateName = "dockerfile.ftl",
            description = "Generates a Dockerfile for the Spring Boot app",
            outputFileExtension = ".dockerfile",
            outputSubDirectory = "",
            javaFile = false
        )
    }
)
public class SpringBootTemplateRegistration {
}
