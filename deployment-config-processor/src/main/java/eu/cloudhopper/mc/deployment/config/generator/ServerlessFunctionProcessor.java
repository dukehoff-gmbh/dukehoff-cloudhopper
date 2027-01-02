package eu.cloudhopper.mc.deployment.config.generator;

/*-
 * #%L
 * deployment-config-generator - a library from the "Cloudhopper" project.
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
// Annotation Processor
import eu.cloudhopper.mc.annotations.Function;
import eu.cloudhopper.mc.generator.api.ConfigGenerationException;
import eu.cloudhopper.mc.generator.api.HandlerInfo;
import com.google.auto.service.AutoService;
import eu.cloudhopper.mc.annotations.HeaderParam;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import eu.cloudhopper.mc.annotations.HttpTrigger;
import eu.cloudhopper.mc.annotations.PathParam;
import eu.cloudhopper.mc.annotations.QueryParam;
import eu.cloudhopper.mc.annotations.ScheduledTrigger;
import eu.cloudhopper.mc.annotations.EventSource;
import eu.cloudhopper.mc.annotations.EventTrigger;
import java.util.regex.Pattern;
import eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.MethodHandlerInfo;
import eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo;
import eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType;
import static eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType.BODY;
import static eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType.CONTEXT;
import static eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType.EVENT_METADATA;
import static eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType.HEADER;
import static eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType.QUERY;
import java.util.HashSet;
import javax.annotation.processing.Messager;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;
import static javax.tools.Diagnostic.Kind.ERROR;

@AutoService(Processor.class)
@SupportedAnnotationTypes({"eu.cloudhopper.mc.annotations.Function", "eu.cloudhopper.mc.annotations.Reflective"})
@SupportedOptions({"generatorId", "configOutputDir", "artifactId", "classifier", "version", "targetDir",
        AnnotationFeatureValidator.STRICT_OPTION, "runtime", "nativeArchitecture",
        "nativeReflectionPackages", "project", SmokeClientGenerator.CLIENT_OPTION})
@SupportedSourceVersion(SourceVersion.RELEASE_11)
public class ServerlessFunctionProcessor extends BaseDeploymentInfoProcessor {

    private Types typeUtils;
    private Elements elementUtils;
    private TypeMirror contextType;
    private TypeMirror eventMetadataType;
    private TypeMirror claimsType;
    private TypeMirror storageEventType;
    private TypeMirror pushEventType;

    /**
     * Event source names valid on every target: Azure queue names are the strictest
     * (3-63 lowercase letters, digits and single hyphens); Pub/Sub topics must start with a letter.
     */
    private static final Pattern EVENT_SOURCE_NAME = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");
    /** Table names valid on every target: Azure Table Storage allows only letters and digits. */
    private static final Pattern TABLE_NAME = Pattern.compile("[a-z][a-z0-9]{2,62}");
    private static final Pattern IDENTITY_NAME = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

    /** A {@code @Queue} parameter of a function. */
    private record QueueUse(ExecutableElement method, eu.cloudhopper.mc.generator.api.QueueInfo queue) {
    }

    /** The {@code @Queue} parameters of all functions. */
    private final List<QueueUse> queueUses = new ArrayList<>();
    /** The {@code @Bucket} parameters of all functions. */
    private final List<BucketUse> bucketUses = new ArrayList<>();

    /** A {@code @Bucket} parameter of a function. */
    private record BucketUse(ExecutableElement method, eu.cloudhopper.mc.generator.api.BucketInfo bucket) {
    }

    /** The {@code @Table} parameters of all functions. */
    private final List<TableUse> tableUses = new ArrayList<>();

    /** A {@code @Table} parameter of a function. */
    private record TableUse(ExecutableElement method, eu.cloudhopper.mc.generator.api.TableInfo table) {
    }

    /** A {@code @Push} parameter or an {@code @EventTrigger(source = PUSH)} of a function. */
    private record PushUse(ExecutableElement method, String channel) {
    }

    /** The {@code @Push} parameters of all functions. */
    private final List<PushUse> pushUses = new ArrayList<>();
    /** The {@code @EventTrigger(source = PUSH)} functions. */
    private final List<PushUse> pushTriggers = new ArrayList<>();

    /**
     * The least memory of a Java function on GCP: with less, the JVM exceeds the limit when an
     * instance starts, and Cloud Run ends the instance and answers the request with 503.
     */
    static final int GCP_MIN_MEMORY_MB = 256;
    /** The functions whose memory was raised to {@link #GCP_MIN_MEMORY_MB}. */
    private final List<String> raisedMemory = new ArrayList<>();

    /** The queues functions of the project consume and create ({@code @EventTrigger(QUEUE, create = true)}). */
    private final Set<String> consumedQueues = new HashSet<>();

    /** The functions of the project, by their ID (the lowercase function name). */
    private final java.util.Map<String, String> functionIds = new java.util.HashMap<>();
    /** The operation IDs of the HTTP functions, with the method that has them. */
    private final java.util.Map<String, String> operationIds = new java.util.HashMap<>();

    /** Functions without {@code identity}, by their implicit identity (the lowercase function name). */
    private final java.util.Map<String, String> implicitIdentities = new java.util.HashMap<>();
    /** Methods with an explicit {@code identity}, by that identity. */
    private final java.util.Map<String, List<ExecutableElement>> explicitIdentities = new java.util.HashMap<>();

    @Override
    public synchronized void init(ProcessingEnvironment env) {
        super.init(env);
        this.typeUtils = env.getTypeUtils();
        this.elementUtils = env.getElementUtils();
        this.contextType = elementUtils
                .getTypeElement("eu.cloudhopper.mc.runtime.HandlerContext")
                .asType();
        this.eventMetadataType = elementUtils
                .getTypeElement("eu.cloudhopper.mc.runtime.EventMetadata")
                .asType();
        this.claimsType = elementUtils
                .getTypeElement("eu.cloudhopper.mc.runtime.Claims")
                .asType();
        this.storageEventType = elementUtils
                .getTypeElement("eu.cloudhopper.mc.runtime.StorageEvent")
                .asType();
        this.pushEventType = elementUtils
                .getTypeElement("eu.cloudhopper.mc.runtime.PushEvent")
                .asType();
    }

    /** The smoke test client of the functions. */
    private final SmokeClientGenerator smokeClient = new SmokeClientGenerator();

    /** The metadata of @Reflective types and of -AnativeReflectionPackages. */
    private NativeReflectionMetadata nativeReflection;

    /** The functions of the module by class, for compilations of only some classes. */
    private FunctionFragments fragments;

    @Override
    public boolean process(Set<? extends TypeElement> annoTypes, RoundEnvironment round) {
        if (deploymentGenerator == null) {
            return true;
        }
        if (nativeReflection == null) {
            nativeReflection = new NativeReflectionMetadata(processingEnv);
        }
        nativeReflection.process(round);
        if (fragments == null) {
            fragments = new FunctionFragments(processingEnv, java.nio.file.Path.of(targetDir));
            // the functions of classes this compilation does not compile first: an error about a
            // clash with a compiled function then points to the compiled one
            for (FunctionFragments.Replayed replayed : fragments.replay(round)) {
                processFunction(replayed.method(), replayed.annotations(), false);
            }
        }
        for (Element e : round.getElementsAnnotatedWith(Function.class)) {
            processFunction((ExecutableElement) e, FunctionFragments.SOURCE, true);
        }

        if (round.processingOver()) {
            writeSmokeClient();
            checkQueues();
            checkPushChannels();
            reportRaisedMemory();
            checkBuckets();
            checkTables();
            fragments.save();
            try {
                deploymentGenerator.finalizeConfig(generatorId, configOutputDir);
            } catch (ConfigGenerationException e) {
                processingEnv.getMessager().printMessage(ERROR, e.getMessage());
            }
        }

        return true;
    }

    /**
     * Generates the handler and the deployment configuration of a function.
     *
     * @param annotations the annotations of the function and its parameters
     * @param compiled    whether this compilation compiles the function's class; else it is
     *                    replayed from {@link FunctionFragments}
     */
    private void processFunction(ExecutableElement m, FunctionFragments.Annotations annotations, boolean compiled) {
        TypeElement cls = (TypeElement) m.getEnclosingElement();
        Function fn = annotations.of(m, Function.class);
        HttpTrigger http = annotations.of(m, HttpTrigger.class);
        ScheduledTrigger sched = annotations.of(m, ScheduledTrigger.class);
        EventTrigger event = annotations.of(m, EventTrigger.class);
        if (featureValidator != null && compiled) {
            featureValidator.validate(m);
        }

        List<ParamInfo> params = new ArrayList<>();
        for (VariableElement p : m.getParameters()) {
            TypeMirror tm = p.asType();
            String name = annotations.nameOf(p);
            if (typeUtils.isSameType(tm, contextType)) {
                params.add(new ParamInfo(CONTEXT, null, tm.toString(), name));
            } else if (typeUtils.isSameType(tm, eventMetadataType)) {
                params.add(new ParamInfo(EVENT_METADATA, null, tm.toString(), name));
            } else if (typeUtils.isSameType(tm, claimsType)) {
                params.add(new ParamInfo(ParamType.CLAIMS, null, tm.toString(), name));
            } else if (annotations.of(p, eu.cloudhopper.mc.annotations.ClaimParam.class) != null) {
                params.add(new ParamInfo(ParamType.CLAIM,
                        annotations.of(p, eu.cloudhopper.mc.annotations.ClaimParam.class).value(), tm.toString(), name));
            } else if (annotations.of(p, PathParam.class) != null) {
                PathParam ann = annotations.of(p, PathParam.class);

                String pathParamName = ann.value().isBlank()
                        ? annotations.nameOf(p)
                        : ann.value();
                params.add(new ParamInfo(ParamType.PATH, pathParamName, p.asType().toString(), annotations.nameOf(p)));

            } else if (annotations.of(p, QueryParam.class) != null) {
                QueryParam queryParamAnnotation = annotations.of(p, QueryParam.class);
                String queryParamName = queryParamAnnotation.value().isBlank()
                        ? annotations.nameOf(p)
                        : queryParamAnnotation.value();
                String queryDefault = requestDefault(p, queryParamAnnotation.defaultValue(), "@QueryParam");
                if (queryDefault == INVALID_DEFAULT) {
                    return;
                }
                params.add(new ParamInfo(QUERY,
                        queryParamName,
                        tm.toString(), name, queryDefault));
            } else if (annotations.of(p, eu.cloudhopper.mc.annotations.Queue.class) != null) {
                var queue = annotations.of(p, eu.cloudhopper.mc.annotations.Queue.class);
                params.add(new ParamInfo(ParamType.QUEUE, queue.name(), tm.toString(), name,
                        String.valueOf(queue.existing())));
            } else if (annotations.of(p, eu.cloudhopper.mc.annotations.Push.class) != null) {
                params.add(new ParamInfo(ParamType.PUSH,
                        annotations.of(p, eu.cloudhopper.mc.annotations.Push.class).name(), tm.toString(), name));
            } else if (annotations.of(p, eu.cloudhopper.mc.annotations.Bucket.class) != null) {
                var bucket = annotations.of(p, eu.cloudhopper.mc.annotations.Bucket.class);
                // access and existing, e.g. "READ_WRITE:false"
                params.add(new ParamInfo(ParamType.BUCKET, bucket.name(), tm.toString(), name,
                        bucket.access().name() + ":" + bucket.existing()));
            } else if (annotations.of(p, eu.cloudhopper.mc.annotations.Table.class) != null) {
                var table = annotations.of(p, eu.cloudhopper.mc.annotations.Table.class);
                // access and existing, e.g. "READ_WRITE:false"
                params.add(new ParamInfo(ParamType.TABLE, table.name(), tm.toString(), name,
                        table.access().name() + ":" + table.existing()));
            } else if (annotations.of(p, org.eclipse.microprofile.config.inject.ConfigProperty.class) != null) {
                var config = annotations.of(p, org.eclipse.microprofile.config.inject.ConfigProperty.class);
                params.add(new ParamInfo(ParamType.CONFIG, config.name(), tm.toString(), name,
                        config.defaultValue()));
            } else if (annotations.of(p, HeaderParam.class) != null) {
                HeaderParam header = annotations.of(p, HeaderParam.class);
                String headerDefault = requestDefault(p, header.defaultValue(), "@HeaderParam");
                if (headerDefault == INVALID_DEFAULT) {
                    return;
                }
                params.add(new ParamInfo(HEADER, header.value(), tm.toString(), name, headerDefault));
            } else {
                params.add(new ParamInfo(BODY, null, tm.toString(), name));
            }
        }

        boolean authenticated = http != null && (http.authenticated() || http.scopes().length > 0);
        if (!validateFunctionName(m, fn) || !validateOperationId(m, fn, http) || !validateParams(m, params) || (event != null && !validateEventTrigger(m, event, params))
                || !validateIdentity(m, fn) || !validateClaims(m, params, authenticated)
                || !validateNativeImage(m, fn) || !validateProvisionedConcurrency(m, fn) || !validateInstances(m, fn)) {
            return;
        }
        String pkg = elementUtils.getPackageOf(cls).getQualifiedName().toString();
        String handlerCN = cls.getSimpleName() + "_" + m.getSimpleName() + "_Handler";
        String serviceFQ = cls.getQualifiedName().toString();
        String bodyType = params.stream()
                .filter(pi -> pi.getType() == BODY)
                .map(ParamInfo::getTypeName)
                .findFirst().orElse("java.lang.Void");
        String returnType = m.getReturnType().toString();

        MethodHandlerInfo info = new MethodHandlerInfo(
                pkg, handlerCN, serviceFQ,
                m.getSimpleName().toString(),
                bodyType, returnType, params,
                !m.getThrownTypes().isEmpty()
        );
        info.setAuthentication(authenticated, http == null ? List.of() : List.of(http.scopes()));
        List<Map.Entry<String, Boolean>> primeMethods = primeMethods(cls);
        if (primeMethods == null) {
            return;
        }
        info.setPrimeMethods(primeMethods);
        try {
            HandlerGenerator.generateHandler(info, processingEnv.getFiler());
        } catch (Exception ex) {
            processingEnv.getMessager().printMessage(ERROR,
                    "Failed to generate adapter: " + ex.getMessage(), m);
            return;
        }
        String adapterSimpleName = info.getHandlerClassName();
        String adapterFQN = info.getPackageName() + "." + adapterSimpleName;
        if ("void".equals(returnType)) {
            returnType = "java.lang.Void";
        }

        int memory = fn.memory();
        if (generatorId != null && generatorId.startsWith("gcp") && memory < GCP_MIN_MEMORY_MB) {
            memory = GCP_MIN_MEMORY_MB;
            raisedMemory.add(fn.name() + " (" + fn.memory() + " MB)");
        }
        HandlerInfo hinfo = new HandlerInfo(
                fn.name(), memory, fn.timeout(), fn.minInstances(), fn.extensions(), fn.identity(),
                adapterSimpleName,
                adapterFQN, pkg,
                m.getSimpleName().toString(),
                bodyType, returnType,
                artifactId, version, classifier, targetDir
        );
        hinfo.setMaxInstances(fn.maxInstances());
        hinfo.setHttpOnly(http != null && sched == null && event == null);
        List<eu.cloudhopper.mc.generator.api.QueueInfo> queues = params.stream()
                .filter(pi -> pi.getType() == ParamType.QUEUE)
                .map(pi -> new eu.cloudhopper.mc.generator.api.QueueInfo(pi.getName(),
                        Boolean.parseBoolean(pi.getDefaultValue())))
                .toList();
        hinfo.setPublishedQueues(queues);
        queues.forEach(q -> queueUses.add(new QueueUse(m, q)));
        if (event != null && event.source() == eu.cloudhopper.mc.annotations.EventSource.QUEUE && event.create()) {
            consumedQueues.add(event.name());
        }
        List<String> pushChannels = params.stream()
                .filter(pi -> pi.getType() == ParamType.PUSH)
                .map(ParamInfo::getName)
                .distinct()
                .toList();
        hinfo.setPushChannels(pushChannels);
        pushChannels.forEach(c -> pushUses.add(new PushUse(m, c)));
        if (event != null && event.source() == EventSource.PUSH) {
            pushTriggers.add(new PushUse(m, event.name()));
        }
        List<eu.cloudhopper.mc.generator.api.BucketInfo> buckets = params.stream()
                .filter(pi -> pi.getType() == ParamType.BUCKET)
                .map(pi -> new eu.cloudhopper.mc.generator.api.BucketInfo(pi.getName(),
                        pi.getDefaultValue().split(":")[0], Boolean.parseBoolean(pi.getDefaultValue().split(":")[1])))
                .toList();
        hinfo.setBuckets(buckets);
        buckets.forEach(b -> bucketUses.add(new BucketUse(m, b)));
        List<eu.cloudhopper.mc.generator.api.TableInfo> tables = params.stream()
                .filter(pi -> pi.getType() == ParamType.TABLE)
                .map(pi -> new eu.cloudhopper.mc.generator.api.TableInfo(pi.getName(),
                        pi.getDefaultValue().split(":")[0], Boolean.parseBoolean(pi.getDefaultValue().split(":")[1])))
                .toList();
        hinfo.setTables(tables);
        BindingTypes bindingTypes = new BindingTypes(elementUtils).add(m.getReturnType());
        m.getParameters().forEach(p -> bindingTypes.add(p.asType()));
        hinfo.setBindingTypes(bindingTypes.names());
        tables.forEach(t -> tableUses.add(new TableUse(m, t)));
        List<eu.cloudhopper.mc.generator.api.ConfigPropertyInfo> configProperties = new ArrayList<>(params.stream()
                .filter(pi -> pi.getType() == ParamType.CONFIG)
                .map(pi -> new eu.cloudhopper.mc.generator.api.ConfigPropertyInfo(pi.getName(),
                        !pi.getTypeName().startsWith("java.util.Optional<")
                        && org.eclipse.microprofile.config.inject.ConfigProperty.UNCONFIGURED_VALUE.equals(pi.getDefaultValue())))
                .toList());
        if (authenticated) {
            // the provider of the tokens, passed like any other configuration property
            for (String[] auth : new String[][] {
                    {eu.cloudhopper.mc.runtime.Authenticator.ISSUER, "true"},
                    {eu.cloudhopper.mc.runtime.Authenticator.AUDIENCE, "true"},
                    {eu.cloudhopper.mc.runtime.Authenticator.JWKS_URI, "false"},
                    {eu.cloudhopper.mc.runtime.Authenticator.JWKS, "false"},
                    {eu.cloudhopper.mc.runtime.Authenticator.REQUIRED_CLAIMS, "false"}}) {
                if (configProperties.stream().noneMatch(c -> c.getName().equals(auth[0]))) {
                    configProperties.add(new eu.cloudhopper.mc.generator.api.ConfigPropertyInfo(auth[0],
                            Boolean.parseBoolean(auth[1])));
                }
            }
        }
        hinfo.setConfigProperties(configProperties);
        try {
            deploymentGenerator.generateServerlessFunctionConfiguration(
                    generatorId, configOutputDir, hinfo, processingEnv);
            if (http != null) {
                deploymentGenerator.generateApiResourceAndIntegration(
                        generatorId, configOutputDir, hinfo, http, processingEnv);
            }
            if (sched != null) {
                deploymentGenerator.generateScheduledTrigger(
                        generatorId, configOutputDir, hinfo, sched, processingEnv);
            }
            if (event != null) {
                deploymentGenerator.generateEventTrigger(
                        generatorId, configOutputDir, hinfo, event, processingEnv);
            }
            smokeClient.add(smokeFunction(m, fn, http, sched, event, params, pkg));
            if (compiled) {
                fragments.record(cls, m);
            }
        } catch (ConfigGenerationException cex) {
            processingEnv.getMessager().printMessage(ERROR,
                    cex.getMessage(), m);
        }
    }

    /** {@link #requestDefault}: the default cannot be converted, an error is reported. */
    private static final String INVALID_DEFAULT = new String("invalid default");

    /**
     * The default of a query or header parameter: {@code null} without one; the build fails, with
     * {@link #INVALID_DEFAULT}, when it cannot be converted to the parameter's type with the rules
     * of the request's values.
     */
    private String requestDefault(VariableElement parameter, String defaultValue, String annotation) {
        if (QueryParam.NO_DEFAULT.equals(defaultValue)) {
            return null;
        }
        String type = parameter.asType().toString();
        if (!eu.cloudhopper.mc.runtime.ParamConverters.converts(type, defaultValue)) {
            processingEnv.getMessager().printMessage(ERROR, annotation + "(defaultValue = \"" + defaultValue
                    + "\") of parameter '" + parameter.getSimpleName() + "' is not a valid " + type, parameter);
            return INVALID_DEFAULT;
        }
        return defaultValue;
    }

    /** A function for the smoke test client: its trigger and the parameters a caller passes. */
    private SmokeClientGenerator.Fn smokeFunction(ExecutableElement m, Function fn, HttpTrigger http,
            ScheduledTrigger sched, EventTrigger event, List<ParamInfo> params, String pkg) {
        String id = fn.name().toLowerCase(java.util.Locale.ROOT);
        String kind = http != null ? "http" : sched != null ? "schedule" : event != null ? "event" : "direct";
        java.util.Set<ParamType> passed = switch (kind) {
            case "http" -> java.util.EnumSet.of(ParamType.PATH, QUERY, HEADER, BODY);
            case "schedule" -> java.util.EnumSet.noneOf(ParamType.class);
            default -> java.util.EnumSet.of(BODY);
        };
        List<SmokeClientGenerator.Param> callerParams = new ArrayList<>();
        for (int i = 0; i < params.size(); i++) {
            ParamInfo p = params.get(i);
            if (passed.contains(p.getType())) {
                callerParams.add(new SmokeClientGenerator.Param(p.getType(), p.getName(),
                        m.getParameters().get(i).asType(), p.getVarName(),
                        p.getType() == QUERY || p.getType() == HEADER ? p.getDefaultValue() : null));
            }
        }
        String method = http != null ? http.method().toUpperCase(java.util.Locale.ROOT) : "POST";
        String path = switch (kind) {
            case "http" -> http.path();
            case "schedule" -> "/schedules/" + id;
            case "event" -> "/events/" + id;
            default -> "/functions/" + id;
        };
        TypeMirror result = kind.equals("schedule") || kind.equals("event")
                ? typeUtils.getNoType(javax.lang.model.type.TypeKind.VOID) : m.getReturnType();
        return new SmokeClientGenerator.Fn(fn.name(), kind, method, path, callerParams, result, pkg);
    }

    /** At the end of processing: writes the smoke test client, if there are functions. */
    private void writeSmokeClient() {
        if (smokeClient.isEmpty()) {
            return;
        }
        try {
            java.nio.file.Path file = smokeClient.write(java.nio.file.Path.of(targetDir),
                    processingEnv.getOptions().get(SmokeClientGenerator.CLIENT_OPTION), artifactId, generatorId, typeUtils);
            processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE, "Smoke test client: " + file);
        } catch (java.io.IOException | RuntimeException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "Cannot write the smoke test client: " + e.getMessage());
        }
    }

    /**
     * At the end of processing: all {@code @Bucket} parameters of one name agree on
     * {@code existing}, since the generator either creates that bucket or uses it as it is, and the
     * target's runtime module for {@code @Bucket} is on the classpath.
     */
    private void checkBuckets() {
        Map<String, BucketUse> first = new HashMap<>();
        for (BucketUse use : bucketUses) {
            BucketUse other = first.putIfAbsent(use.bucket().getName(), use);
            if (other != null && other.bucket().isExisting() != use.bucket().isExisting()) {
                processingEnv.getMessager().printMessage(ERROR,
                        "@Bucket(name = \"" + use.bucket().getName() + "\") on " + use.method().getSimpleName()
                        + " declares existing = " + use.bucket().isExisting() + ", but on "
                        + other.method().getSimpleName() + " existing = " + other.bucket().isExisting()
                        + "; all parameters of one bucket must agree", use.method());
            }
        }
        checkRuntimeModule(eu.cloudhopper.mc.annotations.Bucket.class, "use buckets (@Bucket)",
                bucketUses.isEmpty() ? null : bucketUses.get(0).method());
    }

    /**
     * At the end of processing: all {@code @Table} parameters of one name agree on
     * {@code existing}, and the target's runtime module for {@code @Table} is on the classpath.
     */
    private void checkTables() {
        Map<String, TableUse> first = new HashMap<>();
        for (TableUse use : tableUses) {
            TableUse other = first.putIfAbsent(use.table().getName(), use);
            if (other != null && other.table().isExisting() != use.table().isExisting()) {
                processingEnv.getMessager().printMessage(ERROR,
                        "@Table(name = \"" + use.table().getName() + "\") on " + use.method().getSimpleName()
                        + " declares existing = " + use.table().isExisting() + ", but on "
                        + other.method().getSimpleName() + " existing = " + other.table().isExisting()
                        + "; all parameters of one table must agree", use.method());
            }
        }
        checkRuntimeModule(eu.cloudhopper.mc.annotations.Table.class, "use tables (@Table)",
                tableUses.isEmpty() ? null : tableUses.get(0).method());
    }

    /** At the end of processing: one note on the functions that get more memory than declared. */
    private void reportRaisedMemory() {
        if (raisedMemory.isEmpty()) {
            return;
        }
        processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE, "Generator '" + generatorId + "' deploys "
                + raisedMemory.size() + " function(s) with " + GCP_MIN_MEMORY_MB + " MB instead of less: "
                + String.join(", ", raisedMemory) + ". A Java function with less memory exceeds the limit when an"
                + " instance starts on GCP. Declare @Function(memory = " + GCP_MIN_MEMORY_MB + ") or more to"
                + " make this explicit.");
    }

    /**
     * At the end of processing: every project queue a function sends to is created by a queue
     * trigger of the project, and the target's runtime module for {@code @Queue} is on the classpath.
     */
    private void checkQueues() {
        for (QueueUse use : queueUses) {
            if (!use.queue().isExisting() && !consumedQueues.contains(use.queue().getName())) {
                processingEnv.getMessager().printMessage(ERROR,
                        "@Queue(name = \"" + use.queue().getName() + "\") on " + use.method().getSimpleName()
                        + ": no function of the project consumes this queue with @EventTrigger(source = QUEUE, name = \""
                        + use.queue().getName() + "\"), so nothing would create it. For a queue another system owns,"
                        + " declare @Queue(name = \"" + use.queue().getName() + "\", existing = true)", use.method());
            }
        }
        checkRuntimeModule(eu.cloudhopper.mc.annotations.Queue.class, "send to queues (@Queue)",
                queueUses.isEmpty() ? null : queueUses.get(0).method());
    }

    /**
     * At the end of processing: a function that listens to a push channel has a channel that
     * some function hands out tickets for, and the target's runtime module for {@code @Push} is
     * on the classpath.
     */
    private void checkPushChannels() {
        Set<String> used = new HashSet<>();
        pushUses.forEach(use -> used.add(use.channel()));
        for (PushUse trigger : pushTriggers) {
            if (!used.contains(trigger.channel())) {
                processingEnv.getMessager().printMessage(ERROR,
                        "@EventTrigger(source = PUSH, name = \"" + trigger.channel() + "\") on "
                        + trigger.method().getSimpleName() + ": no function of the project has a parameter"
                        + " @Push(name = \"" + trigger.channel() + "\") PushChannel<...>, so no browser can"
                        + " connect to this channel", trigger.method());
            }
        }
        checkRuntimeModule(eu.cloudhopper.mc.annotations.Push.class, "push to browsers (@Push)",
                pushUses.isEmpty() ? null : pushUses.get(0).method());
    }

    /**
     * At the end of processing: the target's runtime module for a parameter annotation is on the
     * classpath if a function uses the annotation.
     *
     * @param annotation the parameter annotation
     * @param what       what the functions do, for the message, e.g. "use buckets (@Bucket)"
     * @param user       a function that uses the annotation, or {@code null} if none does
     */
    private void checkRuntimeModule(Class<?> annotation, String what, ExecutableElement user) {
        if (user == null || generatorFeatureInfo == null) {
            return;
        }
        generatorFeatureInfo.getFeatures().stream()
                .filter(f -> annotation.getName().equals(f.getSupportedAnnotation()))
                .filter(f -> f.getRuntimeClass() != null && f.getRuntimeModule() != null)
                .findFirst()
                .filter(f -> processingEnv.getElementUtils().getTypeElement(f.getRuntimeClass()) == null)
                .ifPresent(f -> processingEnv.getMessager().printMessage(ERROR,
                        "Functions " + what + ", and generator '" + generatorId + "' needs the runtime module "
                        + f.getRuntimeModule() + " for that: add it as a dependency", user));
    }

    /**
     * Checks the identity name and that an explicit identity is not also the implicit identity of a
     * function without one: both would silently run as one identity.
     */
    /**
     * The {@code @OnPrime} methods of a function class: without parameters and not private.
     *
     * @return the methods (name to static), or {@code null} after an error
     */
    private List<Map.Entry<String, Boolean>> primeMethods(TypeElement cls) {
        List<Map.Entry<String, Boolean>> methods = new ArrayList<>();
        boolean valid = true;
        for (ExecutableElement method : javax.lang.model.util.ElementFilter.methodsIn(cls.getEnclosedElements())) {
            if (method.getAnnotation(eu.cloudhopper.mc.annotations.OnPrime.class) == null) {
                continue;
            }
            if (!method.getParameters().isEmpty() || method.getModifiers().contains(javax.lang.model.element.Modifier.PRIVATE)) {
                processingEnv.getMessager().printMessage(ERROR, "@OnPrime method " + method.getSimpleName()
                        + " must have no parameters and must not be private", method);
                valid = false;
                continue;
            }
            methods.add(Map.entry(method.getSimpleName().toString(),
                    method.getModifiers().contains(javax.lang.model.element.Modifier.STATIC)));
        }
        return valid ? methods : null;
    }

    /**
     * A native image ({@code -Aruntime=native}) is one executable for all functions, built for
     * one architecture ({@code -AnativeArchitecture}, arm64 by default): a function that asks
     * for another architecture cannot run it. SnapStart exists only for the Java runtime.
     */
    private boolean validateNativeImage(ExecutableElement method, Function fn) {
        if (!"native".equals(java.util.Objects.requireNonNullElse(processingEnv.getOptions().get("runtime"), "jvm").trim())) {
            return true;
        }
        String architecture = java.util.Objects.requireNonNullElse(processingEnv.getOptions().get("nativeArchitecture"), "arm64").trim();
        boolean valid = true;
        for (eu.cloudhopper.mc.annotations.Extension extension : fn.extensions()) {
            if (eu.cloudhopper.mc.annotations.ExtensionKeys.Aws.Architecture.KEY.equals(extension.name())
                    && !architecture.equals(extension.value())) {
                processingEnv.getMessager().printMessage(ERROR, "Function " + fn.name() + " asks for the architecture "
                        + extension.value() + ", but the native image is built for " + architecture
                        + ": one executable serves all functions. Remove the extension or build for "
                        + extension.value() + " (-AnativeArchitecture).", method);
                valid = false;
            }
            if (eu.cloudhopper.mc.annotations.ExtensionKeys.Aws.SnapStart.KEY.equals(extension.name())) {
                processingEnv.getMessager().printMessage(javax.tools.Diagnostic.Kind.WARNING, "Function " + fn.name()
                        + ": SnapStart is only available for the Java runtime and is ignored for the native image,"
                        + " which starts without it.", method);
            }
        }
        return valid;
    }

    /** {@code maxInstances} is 0 (no limit of its own) or at least {@code minInstances}. */
    private boolean validateInstances(ExecutableElement method, Function fn) {
        if (fn.maxInstances() < 0) {
            processingEnv.getMessager().printMessage(ERROR, "Function " + fn.name() + " has maxInstances = "
                    + fn.maxInstances() + ": use 0 for no limit of its own, or a positive number.", method);
            return false;
        }
        if (fn.maxInstances() > 0 && fn.maxInstances() < fn.minInstances()) {
            processingEnv.getMessager().printMessage(ERROR, "Function " + fn.name() + " has maxInstances = "
                    + fn.maxInstances() + ", less than its minInstances = " + fn.minInstances() + ".", method);
            return false;
        }
        return true;
    }

    /**
     * On AWS, {@code minInstances} is provisioned concurrency, which Lambda does not combine with
     * SnapStart on the same version.
     */
    private boolean validateProvisionedConcurrency(ExecutableElement method, Function fn) {
        if (fn.minInstances() <= 0 || !generatorId.startsWith("aws")) {
            return true;
        }
        for (eu.cloudhopper.mc.annotations.Extension extension : fn.extensions()) {
            if (eu.cloudhopper.mc.annotations.ExtensionKeys.Aws.SnapStart.KEY.equals(extension.name())
                    && eu.cloudhopper.mc.annotations.ExtensionKeys.Aws.SnapStart.Values.PUBLISHED_VERSIONS.equals(extension.value())
                    && !"native".equals(java.util.Objects.requireNonNullElse(processingEnv.getOptions().get("runtime"), "jvm").trim())) {
                processingEnv.getMessager().printMessage(ERROR, "Function " + fn.name() + " has minInstances = "
                        + fn.minInstances() + " and SnapStart: on AWS, minInstances is provisioned concurrency,"
                        + " which Lambda does not combine with SnapStart. Remove one of them.", method);
                return false;
            }
        }
        return true;
    }

    /**
     * The function ID (the lowercase name) is the name of the deployed function, of its resources
     * and of its tag {@code cloudhopper:function}: two functions of a project must not share it.
     */
    private boolean validateFunctionName(ExecutableElement method, Function fn) {
        String id = fn.name().toLowerCase();
        String where = ((TypeElement) method.getEnclosingElement()).getQualifiedName() + "." + method.getSimpleName();
        String other = functionIds.putIfAbsent(id, where);
        if (other != null && !other.equals(where)) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@Function name '" + fn.name() + "' is already the name of the function " + other
                    + " (function names are compared without case)", method);
            return false;
        }
        return true;
    }

    /**
     * The operation ID names the route in the generated OpenAPI description (on GCP, the API
     * Gateway's): without {@code operationId} it is the function ID (the lowercase name), and two routes of a
     * project must not share it.
     */
    private boolean validateOperationId(ExecutableElement method, Function fn, HttpTrigger http) {
        if (http == null) {
            return true;
        }
        String id = http.operationId().isEmpty() ? fn.name().toLowerCase() : http.operationId();
        String where = ((TypeElement) method.getEnclosingElement()).getQualifiedName() + "." + method.getSimpleName();
        String other = operationIds.putIfAbsent(id, where);
        if (other != null && !other.equals(where)) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@HttpTrigger operationId '" + id + "' is already the operationId of " + other
                    + (http.operationId().isEmpty() ? " (without operationId, the function's name in lower case is used)" : ""), method);
            return false;
        }
        return true;
    }

    private boolean validateIdentity(ExecutableElement method, Function fn) {
        String identity = fn.identity();
        if (identity.isEmpty()) {
            String implicit = fn.name().toLowerCase();
            implicitIdentities.put(implicit, fn.name());
            for (ExecutableElement other : explicitIdentities.getOrDefault(implicit, List.of())) {
                reportIdentityClash(other, implicit, fn.name());
            }
            return true;
        }
        if (identity.length() > 32 || !IDENTITY_NAME.matcher(identity).matches()) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@Function identity '" + identity + "' is not valid on every target: use up to 32 lowercase"
                    + " letters, digits and single hyphens, starting with a letter", method);
            return false;
        }
        explicitIdentities.computeIfAbsent(identity, k -> new ArrayList<>()).add(method);
        String function = implicitIdentities.get(identity);
        if (function != null) {
            reportIdentityClash(method, identity, function);
            return false;
        }
        return true;
    }

    private void reportIdentityClash(ExecutableElement method, String identity, String function) {
        processingEnv.getMessager().printMessage(ERROR,
                "@Function identity '" + identity + "' is also the identity of function '" + function
                + "', which has no identity of its own declared; both would run as one identity. Use another"
                + " identity name, or declare identity = \"" + identity + "\" on '" + function
                + "' as well if they should share it", method);
    }

    private boolean validateEventTrigger(ExecutableElement method, EventTrigger event, List<ParamInfo> params) {
        String name = event.name();
        if (name.length() < 3 || name.length() > 63 || !EVENT_SOURCE_NAME.matcher(name).matches()) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@EventTrigger name '" + name + "' is not valid on every target: use 3 to 63 lowercase"
                    + " letters, digits and single hyphens, starting with a letter.", method);
            return false;
        }
        if (event.source() == EventSource.STORAGE || event.source() == EventSource.PUSH) {
            TypeMirror expected = event.source() == EventSource.STORAGE ? storageEventType : pushEventType;
            for (VariableElement p : method.getParameters()) {
                boolean isBody = params.stream().anyMatch(pi -> pi.getType() == BODY
                        && pi.getVarName().equals(p.getSimpleName().toString()));
                if (isBody && !typeUtils.isSameType(p.asType(), expected)) {
                    processingEnv.getMessager().printMessage(ERROR,
                            "A function with @EventTrigger(source = " + event.source() + ") receives a "
                            + expected + "; parameter '" + p.getSimpleName()
                            + "' has type " + p.asType() + ".", p);
                    return false;
                }
            }
        }
        return true;
    }

    private static final java.util.Set<String> CLAIM_TYPES = java.util.Set.of("java.lang.String", "java.lang.Long",
            "java.lang.Integer", "java.lang.Double", "java.lang.Boolean", "java.util.List<java.lang.String>");

    /** Claims exist only on routes that require a token. */
    private boolean validateClaims(ExecutableElement method, List<ParamInfo> params, boolean authenticated) {
        Messager messager = processingEnv.getMessager();
        for (ParamInfo p : params) {
            if (p.getType() != ParamType.CLAIM && p.getType() != ParamType.CLAIMS) {
                continue;
            }
            if (!authenticated) {
                messager.printMessage(Diagnostic.Kind.ERROR, "Parameter '" + p.getVarName() + "' of "
                        + method.getSimpleName() + " reads the caller's token: the route needs"
                        + " @HttpTrigger(authenticated = true)", method);
                return false;
            }
            if (p.getType() == ParamType.CLAIM && !CLAIM_TYPES.contains(p.getTypeName())) {
                messager.printMessage(Diagnostic.Kind.ERROR, "@ClaimParam on parameter '" + p.getVarName() + "' of "
                        + method.getSimpleName() + " needs the type String, Long, Integer, Double, Boolean or"
                        + " List<String>, not " + p.getTypeName(), method);
                return false;
            }
        }
        return true;
    }

    private boolean validateParams(ExecutableElement method,
            List<ParamInfo> params) {
        Messager messager = processingEnv.getMessager();

        // Count body params
        long bodyCount = params.stream()
                .filter(p -> p.getType() == ParamInfo.ParamType.BODY)
                .count();
        if (bodyCount > 1) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Method " + method.getSimpleName()
                    + " has more than one un-annotated body parameter; only one is allowed.",
                    method);
            return false;
        }

        for (ParamInfo p : params) {
            if (p.getType() == ParamInfo.ParamType.QUEUE
                    && !p.getTypeName().startsWith("eu.cloudhopper.mc.runtime.Publisher<")) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Queue on parameter '" + p.getVarName() + "' of " + method.getSimpleName()
                        + " needs the type Publisher<T>, e.g. Publisher<Order>", method);
                return false;
            }
        }

        for (ParamInfo p : params) {
            if (p.getType() != ParamInfo.ParamType.PUSH) {
                continue;
            }
            if (!p.getTypeName().startsWith("eu.cloudhopper.mc.runtime.PushChannel<")) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Push on parameter '" + p.getVarName() + "' of " + method.getSimpleName()
                        + " needs the type PushChannel<T>, e.g. PushChannel<GameState>", method);
                return false;
            }
            if (p.getName().length() < 3 || p.getName().length() > 63
                    || !EVENT_SOURCE_NAME.matcher(p.getName()).matches()) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Push(name = \"" + p.getName() + "\") on " + method.getSimpleName()
                        + ": use 3 to 63 lowercase letters, digits and single hyphens, starting with a letter,"
                        + " so that the name is valid on every target", method);
                return false;
            }
        }

        for (ParamInfo p : params) {
            if (p.getType() != ParamInfo.ParamType.BUCKET) {
                continue;
            }
            if (!p.getTypeName().equals("eu.cloudhopper.mc.runtime.BlobStore")) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Bucket on parameter '" + p.getVarName() + "' of " + method.getSimpleName()
                        + " needs the type BlobStore", method);
                return false;
            }
            boolean existing = p.getDefaultValue().endsWith(":true");
            if (!existing && (p.getName().length() < 3 || p.getName().length() > 63
                    || !EVENT_SOURCE_NAME.matcher(p.getName()).matches())) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Bucket(name = \"" + p.getName() + "\") on " + method.getSimpleName()
                        + ": use 3 to 63 lowercase letters, digits and single hyphens, starting with a letter,"
                        + " so that the name is valid on every target", method);
                return false;
            }
        }

        for (ParamInfo p : params) {
            if (p.getType() != ParamInfo.ParamType.TABLE) {
                continue;
            }
            if (!p.getTypeName().equals("eu.cloudhopper.mc.runtime.KeyValueStore")) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Table on parameter '" + p.getVarName() + "' of " + method.getSimpleName()
                        + " needs the type KeyValueStore", method);
                return false;
            }
            boolean existing = p.getDefaultValue().endsWith(":true");
            if (!existing && !TABLE_NAME.matcher(p.getName()).matches()) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@Table(name = \"" + p.getName() + "\") on " + method.getSimpleName()
                        + ": use 3 to 63 lowercase letters and digits, starting with a letter,"
                        + " so that the name is valid on every target", method);
                return false;
            }
        }

        // a parameter has no injection point name to derive the property name from
        for (ParamInfo p : params) {
            if (p.getType() == ParamInfo.ParamType.CONFIG && (p.getName() == null || p.getName().isBlank())) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@ConfigProperty on parameter '" + p.getVarName() + "' of " + method.getSimpleName()
                        + " needs a name, e.g. @ConfigProperty(name = \"report.bucket\")", method);
                return false;
            }
        }

        // Check for duplicate keys in PATH/QUERY/HEADER
        Set<String> seen = new HashSet<>();
        for (ParamInfo p : params) {
            if (p.getType() == ParamInfo.ParamType.PATH
                    || p.getType() == ParamInfo.ParamType.QUERY
                    || p.getType() == ParamInfo.ParamType.HEADER) {
                if (!seen.add(p.getName())) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Duplicate parameter name '" + p.getName()
                            + "' in method " + method.getSimpleName(),
                            method);
                    return false;
                }
            }
        }
        return true;
    }
}
