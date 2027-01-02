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

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import eu.cloudhopper.mc.deployment.config.generator.HandlerGenerator.ParamInfo.ParamType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;

/**
 * Generates the smoke test client of a project: a subclass of
 * {@code eu.cloudhopper.mc.smoke.SmokeClient} with one method per function, with the function's
 * path, query and header parameters, its body and its result type. It is written to
 * {@code <targetDir>/generated-test-sources/cloudhopper}, not through the {@code Filer}, which
 * would put it into the main classes and the jar.
 */
final class SmokeClientGenerator {

    /** The directory of the client, below the build directory. */
    static final String DIRECTORY = "generated-test-sources/cloudhopper";

    /** The processor option with the fully qualified name of the client class. */
    static final String CLIENT_OPTION = "smokeClient";

    private static final ClassName SMOKE_CLIENT = ClassName.get("eu.cloudhopper.mc.smoke", "SmokeClient");
    private static final ClassName SMOKE_RESPONSE = ClassName.get("eu.cloudhopper.mc.smoke", "SmokeResponse");
    private static final ClassName TYPE_REFERENCE = ClassName.get("com.fasterxml.jackson.core.type", "TypeReference");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LINKED_HASH_MAP = ClassName.get("java.util", "LinkedHashMap");
    private static final String HTTP_RESPONSE = "eu.cloudhopper.mc.runtime.HttpResponse";

    /**
     * A parameter of the client method.
     *
     * @param defaultValue the default of a query or header parameter, {@code null} without one
     */
    record Param(ParamType type, String name, TypeMirror javaType, String variable, String defaultValue) {
    }

    /**
     * A function.
     *
     * @param name     the {@code @Function} name
     * @param kind     http, schedule, event or direct (no trigger)
     * @param method   the HTTP method
     * @param path     the path, with placeholders
     * @param params   path, query, header and body parameters, in the order of the function
     * @param result   the result type of the function
     * @param pkg      the package of the function class
     */
    record Fn(String name, String kind, String method, String path, List<Param> params, TypeMirror result, String pkg) {
    }

    private final TreeMap<String, Fn> functions = new TreeMap<>();

    void add(Fn fn) {
        functions.put(fn.name().toLowerCase(Locale.ROOT), fn);
    }

    boolean isEmpty() {
        return functions.isEmpty();
    }

    /**
     * Writes the client.
     *
     * @param targetDir  the build directory
     * @param className  the fully qualified class name, or blank for the default
     * @param artifactId the artifactId, for the default class name
     * @param target     the target, for schedules and events
     * @return the file
     */
    Path write(Path targetDir, String className, String artifactId, String target, Types types) throws IOException {
        ClassName client = className(className, artifactId);
        TypeSpec.Builder type = TypeSpec.classBuilder(client).addModifiers(Modifier.PUBLIC).superclass(SMOKE_CLIENT)
                .addJavadoc("The smoke test client of the functions of this project, generated by Cloudhopper for the target $L.\n"
                        + "Use it in tests annotated with {@code @CloudhopperSmokeTest}; the base URL is the system property\n"
                        + "{@code cloudhopper.smoke.url}.\n", target);
        type.addField(com.palantir.javapoet.FieldSpec.builder(String.class, "TARGET", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$S", target).addJavadoc("The target this client was generated for.\n").build());
        type.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC)
                .addJavadoc("A client for the base URL {@code cloudhopper.smoke.url}.\n").build());
        type.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC)
                .addParameter(String.class, "baseUrl").addStatement("super(baseUrl)")
                .addJavadoc("A client for the given base URL.\n").build());
        Set<String> methodNames = new HashSet<>();
        for (Fn fn : functions.values()) {
            type.addMethod(method(fn, methodNames, types));
        }
        JavaFile file = JavaFile.builder(client.packageName(), type.build()).skipJavaLangImports(true).build();
        Path directory = targetDir.resolve(DIRECTORY);
        Files.createDirectories(directory);
        return file.writeToPath(directory);
    }

    private static MethodSpec method(Fn fn, Set<String> methodNames, Types types) {
        String id = fn.name().toLowerCase(Locale.ROOT);
        String name = unique(methodName(fn.name()), methodNames);
        TypeName result = resultType(fn.result(), types);
        MethodSpec.Builder method = MethodSpec.methodBuilder(name).addModifiers(Modifier.PUBLIC)
                .returns(ParameterizedTypeName.get(SMOKE_RESPONSE, result));
        String request = fn.method() + " " + fn.path();
        switch (fn.kind()) {
            case "http" -> method.addJavadoc("Calls the function {@code $L}: {@code $L}.\n", fn.name(), request);
            case "schedule" -> method.addJavadoc("Runs the scheduled function {@code $L} once: {@code $L}\n"
                    + "(springboot-http, knative and scaleway-terraform only).\n", fn.name(), request);
            case "event" -> method.addJavadoc("Delivers an event to the function {@code $L}: {@code $L}\n"
                    + "(springboot-http, knative and scaleway-terraform only).\n", fn.name(), request);
            default -> method.addJavadoc("Invokes the function {@code $L} directly: {@code $L}\n"
                    + "(springboot-http, knative and scaleway-terraform only).\n", fn.name(), request);
        }
        if (!fn.kind().equals("http")) {
            method.addStatement("requireDirectEndpoints(TARGET, $S)", "The function " + fn.name());
        }
        CodeBlock.Builder pathParams = CodeBlock.builder();
        CodeBlock.Builder query = CodeBlock.builder();
        CodeBlock.Builder headers = CodeBlock.builder();
        String body = null;
        Set<String> variables = new HashSet<>();
        for (Param p : fn.params()) {
            String variable = unique(SourceVersion.isName(p.variable()) ? p.variable() : "arg", variables);
            TypeName javaType = TypeName.get(p.javaType());
            if (p.defaultValue() != null) {
                // null leaves the parameter out: the function gets its default
                javaType = javaType.box();
                method.addJavadoc("@param $L {@code null} for the default {@code $L}\n", variable, p.defaultValue());
            }
            method.addParameter(ParameterSpec.builder(javaType, variable).build());
            switch (p.type()) {
                case PATH -> pathParams.addStatement("pathParams.put($S, $L)", p.name(), variable);
                case QUERY -> query.addStatement("query.put($S, $L)", p.name(), variable);
                case HEADER -> headers.addStatement("headers.put($S, $L)", p.name(), variable);
                default -> body = variable;
            }
        }
        TypeName objectMap = ParameterizedTypeName.get(MAP, ClassName.get(String.class), ClassName.OBJECT);
        TypeName objectHashMap = ParameterizedTypeName.get(LINKED_HASH_MAP, ClassName.get(String.class), ClassName.OBJECT);
        method.addStatement("$T pathParams = new $T()", objectMap, objectHashMap).addCode(pathParams.build());
        method.addStatement("$T query = new $T()", objectMap, objectHashMap).addCode(query.build());
        method.addStatement("$T headers = new $T()", objectMap, objectHashMap).addCode(headers.build());
        method.addStatement("return call($S, $S, $S, pathParams, query, headers, $L, $L, new $T() {})", id, fn.method(),
                fn.path(), body != null, body == null ? "null" : body, ParameterizedTypeName.get(TYPE_REFERENCE, result));
        return method.build();
    }

    /** The result type: the body of an {@code HttpResponse}, a primitive boxed, {@code Void} for void. */
    static TypeName resultType(TypeMirror result, Types types) {
        if (result.getKind() == TypeKind.VOID) {
            return ClassName.get(Void.class);
        }
        if (result.getKind().isPrimitive()) {
            return TypeName.get(types.boxedClass((javax.lang.model.type.PrimitiveType) result).asType());
        }
        if (result instanceof DeclaredType declared
                && declared.asElement().toString().equals(HTTP_RESPONSE)) {
            List<? extends TypeMirror> args = declared.getTypeArguments();
            if (args.isEmpty() || args.get(0).getKind() == TypeKind.WILDCARD) {
                return ClassName.OBJECT;
            }
            return TypeName.get(args.get(0));
        }
        return TypeName.get(result);
    }

    /** A Java method name from a function name, e.g. "get-order" → "getOrder", "GetOrder" → "getOrder". */
    static String methodName(String functionName) {
        String result = camel(functionName);
        if (result.isEmpty()) {
            return "function";
        }
        if (!Character.isJavaIdentifierStart(result.charAt(0)) || SourceVersion.isKeyword(result) || RESERVED.contains(result)) {
            result = "call" + Character.toUpperCase(result.charAt(0)) + result.substring(1);
        }
        return result;
    }

    /** Lower camel case: "get-order" → "getOrder"; characters that are not part of a Java name separate words. */
    static String camel(String text) {
        StringBuilder name = new StringBuilder();
        boolean upper = false;
        for (char c : text.toCharArray()) {
            if (Character.isJavaIdentifierPart(c) && c != '$') {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = name.length() > 0;
            }
        }
        if (name.length() > 0) {
            name.setCharAt(0, Character.toLowerCase(name.charAt(0)));
        }
        return name.toString();
    }

    /** Methods of SmokeClient and Object that a function method must not hide. */
    private static final Set<String> RESERVED = Set.of("baseUrl", "defaultHeader", "objectMapper", "call",
            "requireDirectEndpoints", "getClass", "hashCode", "equals", "toString", "notify", "notifyAll", "wait",
            "clone", "finalize");

    private static String unique(String name, Set<String> used) {
        String candidate = name;
        for (int i = 2; !used.add(candidate); i++) {
            candidate = name + i;
        }
        return candidate;
    }

    /**
     * The class name: the option, else {@code <ArtifactId>Client} in the common package of the
     * function classes.
     */
    ClassName className(String option, String artifactId) {
        if (option != null && !option.isBlank()) {
            String fqn = option.trim();
            int dot = fqn.lastIndexOf('.');
            return dot < 0 ? ClassName.get("", fqn) : ClassName.get(fqn.substring(0, dot), fqn.substring(dot + 1));
        }
        String camel = artifactId == null || artifactId.equals("default-artifactId") ? "" : camel(artifactId);
        String simple = camel.isEmpty() || !Character.isJavaIdentifierStart(camel.charAt(0)) ? "Functions"
                : Character.toUpperCase(camel.charAt(0)) + camel.substring(1);
        return ClassName.get(commonPackage(), simple + "Client");
    }

    private String commonPackage() {
        List<String> packages = new ArrayList<>();
        functions.values().forEach(fn -> packages.add(fn.pkg()));
        if (packages.isEmpty()) {
            return "";
        }
        String[] common = packages.get(0).split("\\.");
        int length = common.length;
        for (String pkg : packages) {
            String[] parts = pkg.split("\\.");
            int i = 0;
            while (i < Math.min(length, parts.length) && parts[i].equals(common[i])) {
                i++;
            }
            length = i;
        }
        return String.join(".", java.util.Arrays.copyOf(common, length));
    }
}
