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
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.SimpleAnnotationValueVisitor14;
import javax.tools.Diagnostic;

/**
 * The {@code @Function} methods of each class as the last compilation saw them, with their
 * annotations, which the class files do not keep (retention {@code SOURCE}): one file per class
 * under {@code <targetDir>/cloudhopper/functions}.
 * <p>
 * The deployment configuration, the manifest and the smoke test client are assembled from all
 * functions of the module. When javac compiles only some of the classes
 * ({@code -Dmaven.compiler.useIncrementalCompilation=false}, compile-on-save in an IDE), the
 * processor sees only their functions; it replays the functions of the other classes from these
 * files, with the methods of their compiled classes, so that the assembled files still cover all
 * functions. A function whose class or method no longer exists, or whose source file is gone, is
 * dropped.
 */
final class FunctionFragments {

    static final String DIRECTORY = "cloudhopper/functions";

    /** Reads the annotations of an element: from the source, or from a replayed function. */
    interface Annotations {
        <A extends Annotation> A of(Element element, Class<A> type);

        /** The name of an element; class files keep the names of parameters only with {@code -parameters}. */
        default String nameOf(Element element) {
            return element.getSimpleName().toString();
        }
    }

    /** The annotations of the compiled source. */
    static final Annotations SOURCE = Element::getAnnotation;

    /** A function of a class that this compilation does not compile, with its recorded annotations. */
    record Replayed(ExecutableElement method, Annotations annotations) {
    }

    private final ProcessingEnvironment env;
    private final Path directory;
    /** The files of the last compilation, by the binary name of their class. */
    private final Map<String, Properties> previous = new TreeMap<>();
    /** The functions of this compilation, by the binary name of their class. */
    private final Map<String, Properties> current = new TreeMap<>();

    FunctionFragments(ProcessingEnvironment env, Path targetDir) {
        this.env = env;
        this.directory = targetDir.resolve(DIRECTORY);
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".properties")).toList()) {
                Properties properties = new Properties();
                try (Reader in = Files.newBufferedReader(file)) {
                    properties.load(in);
                }
                String name = file.getFileName().toString();
                previous.put(name.substring(0, name.length() - ".properties".length()), properties);
            }
        } catch (IOException | IllegalArgumentException e) {
            warn("Cannot read " + directory + ", the functions of classes that are not compiled now are missing: " + e);
        }
    }

    /**
     * The functions of the classes from the last compilation that this compilation does not
     * compile (in the first round: the classes of the compiled sources are its root elements).
     * They stay recorded; {@link #record} adds the functions of the compiled classes.
     */
    List<Replayed> replay(RoundEnvironment firstRound) {
        Set<String> compiled = new HashSet<>();
        for (Element root : firstRound.getRootElements()) {
            if (root instanceof TypeElement type) {
                compiled.add(env.getElementUtils().getBinaryName(type).toString());
            }
        }
        List<Replayed> replayed = new ArrayList<>();
        for (Map.Entry<String, Properties> entry : previous.entrySet()) {
            String className = entry.getKey();
            if (compiled.contains(outermost(className))) {
                continue; // its functions are those of this compilation
            }
            Properties fragment = entry.getValue();
            TypeElement type = env.getElementUtils().getTypeElement(className.replace('$', '.'));
            if (type == null || !sourceExists(fragment.getProperty("source", ""))) {
                continue;
            }
            Properties kept = new Properties();
            kept.setProperty("source", fragment.getProperty("source", ""));
            int functions = Integer.parseInt(fragment.getProperty("functions", "0"));
            for (int i = 0; i < functions; i++) {
                String prefix = "f." + i;
                ExecutableElement method = method(type, fragment.getProperty(prefix + ".method"),
                        fragment.getProperty(prefix + ".signature"));
                if (method == null) {
                    continue;
                }
                int index = Integer.parseInt(kept.getProperty("functions", "0"));
                String keptPrefix = "f." + index;
                fragment.stringPropertyNames().stream()
                        .filter(k -> k.startsWith(prefix + ".") || k.startsWith(prefix + "@"))
                        .forEach(k -> kept.setProperty(keptPrefix + k.substring(prefix.length()), fragment.getProperty(k)));
                kept.setProperty("functions", Integer.toString(index + 1));
                replayed.add(new Replayed(method, new Recorded(kept, keptPrefix, method)));
            }
            if (kept.containsKey("functions")) {
                current.put(className, kept);
            }
        }
        return replayed;
    }

    /** Records a function of a compiled class, with the annotations of the method and of its parameters. */
    void record(TypeElement type, ExecutableElement method) {
        Properties fragment = current.computeIfAbsent(env.getElementUtils().getBinaryName(type).toString(),
                k -> {
                    Properties p = new Properties();
                    p.setProperty("source", source(type));
                    return p;
                });
        int index = Integer.parseInt(fragment.getProperty("functions", "0"));
        String prefix = "f." + index;
        fragment.setProperty(prefix + ".method", method.getSimpleName().toString());
        fragment.setProperty(prefix + ".signature", signature(method));
        record(fragment, prefix, method);
        List<? extends VariableElement> parameters = method.getParameters();
        for (int i = 0; i < parameters.size(); i++) {
            record(fragment, prefix + ".p." + i, parameters.get(i));
            fragment.setProperty(prefix + ".p." + i + ".name", parameters.get(i).getSimpleName().toString());
        }
        fragment.setProperty("functions", Integer.toString(index + 1));
    }

    /** Writes the functions of this compilation and removes the files of classes without functions. */
    void save() {
        try {
            Files.createDirectories(directory);
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    String name = file.getFileName().toString();
                    if (name.endsWith(".properties")
                            && !current.containsKey(name.substring(0, name.length() - ".properties".length()))) {
                        Files.delete(file);
                    }
                }
            }
            for (Map.Entry<String, Properties> entry : current.entrySet()) {
                try (Writer out = Files.newBufferedWriter(directory.resolve(entry.getKey() + ".properties"))) {
                    entry.getValue().store(out, "the @Function methods of " + entry.getKey()
                            + ", for compilations that do not compile this class");
                }
            }
        } catch (IOException e) {
            warn("Cannot write " + directory + ", a later compilation of only some classes may miss functions: " + e);
        }
    }

    private void warn(String message) {
        env.getMessager().printMessage(Diagnostic.Kind.WARNING, message);
    }

    private static String outermost(String binaryName) {
        int nested = binaryName.indexOf('$');
        return nested < 0 ? binaryName : binaryName.substring(0, nested);
    }

    private String signature(ExecutableElement method) {
        return String.join(",", method.getParameters().stream()
                .map(p -> env.getTypeUtils().erasure(p.asType()).toString()).toList());
    }

    private ExecutableElement method(TypeElement type, String name, String signature) {
        return ElementFilter.methodsIn(type.getEnclosedElements()).stream()
                .filter(m -> m.getSimpleName().contentEquals(name) && signature(m).equals(signature))
                .findFirst().orElse(null);
    }

    /** The source file of a compiled class, if the compiler tells it (javac does). */
    private String source(TypeElement type) {
        try {
            var path = com.sun.source.util.Trees.instance(env).getPath(type);
            return path == null ? "" : path.getCompilationUnit().getSourceFile().toUri().toString();
        } catch (RuntimeException | LinkageError notJavac) {
            return "";
        }
    }

    /** Whether a recorded source file still exists; unknown sources count as existing. */
    private static boolean sourceExists(String source) {
        if (!source.startsWith("file:")) {
            return true;
        }
        try {
            return Files.exists(Path.of(URI.create(source)));
        } catch (RuntimeException e) {
            return true;
        }
    }

    /**
     * Records the annotations of an element: {@code <prefix>@<annotation type>} marks each, its
     * members follow as {@code <prefix>@<annotation type>.<member>}.
     */
    private static void record(Properties fragment, String prefix, Element element) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            record(fragment, prefix, annotation);
        }
    }

    private static void record(Properties fragment, String prefix, AnnotationMirror annotation) {
        String key = prefix + "@" + ((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName();
        fragment.setProperty(key, "");
        annotation.getElementValues().forEach((member, value) ->
                record(fragment, key + "." + member.getSimpleName(), value));
    }

    private static void record(Properties fragment, String key, AnnotationValue value) {
        value.accept(new SimpleAnnotationValueVisitor14<Void, Void>() {
            @Override
            protected Void defaultAction(Object v, Void unused) {
                fragment.setProperty(key, String.valueOf(v));
                return null;
            }

            @Override
            public Void visitType(TypeMirror t, Void unused) {
                fragment.setProperty(key, t.toString());
                return null;
            }

            @Override
            public Void visitEnumConstant(VariableElement c, Void unused) {
                fragment.setProperty(key, c.getSimpleName().toString());
                return null;
            }

            @Override
            public Void visitAnnotation(AnnotationMirror a, Void unused) {
                fragment.setProperty(key, "");
                a.getElementValues().forEach((member, v) -> record(fragment, key + "." + member.getSimpleName(), v));
                return null;
            }

            @Override
            public Void visitArray(List<? extends AnnotationValue> values, Void unused) {
                fragment.setProperty(key + ".length", Integer.toString(values.size()));
                for (int i = 0; i < values.size(); i++) {
                    record(fragment, key + "." + i, values.get(i));
                }
                return null;
            }
        }, null);
    }

    /** The recorded annotations of a replayed function and of its parameters. */
    private static final class Recorded implements Annotations {

        private final Properties fragment;
        private final String prefix;
        private final ExecutableElement method;

        Recorded(Properties fragment, String prefix, ExecutableElement method) {
            this.fragment = fragment;
            this.prefix = prefix;
            this.method = method;
        }

        @Override
        public String nameOf(Element element) {
            int index = method.getParameters().indexOf(element);
            return index < 0 ? element.getSimpleName().toString()
                    : fragment.getProperty(prefix + ".p." + index + ".name", element.getSimpleName().toString());
        }

        @Override
        public <A extends Annotation> A of(Element element, Class<A> type) {
            String elementPrefix;
            if (element.equals(method)) {
                elementPrefix = prefix;
            } else if (element.getKind() == ElementKind.PARAMETER && method.getParameters().contains(element)) {
                elementPrefix = prefix + ".p." + method.getParameters().indexOf(element);
            } else {
                return element.getAnnotation(type);
            }
            String key = elementPrefix + "@" + type.getName();
            if (!fragment.containsKey(key)) {
                // annotations with retention CLASS or RUNTIME are also in the class file
                return element.getAnnotation(type);
            }
            return annotation(type, key);
        }

        private <A extends Annotation> A annotation(Class<A> type, String key) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, m, args) ->
                    switch (m.getName()) {
                        case "annotationType" -> type;
                        case "toString" -> "@" + type.getName();
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> value(key + "." + m.getName(), m.getReturnType(), m.getDefaultValue());
                    }));
        }

        private Object value(String key, Class<?> type, Object defaultValue) {
            if (type.isArray()) {
                String length = fragment.getProperty(key + ".length");
                if (length == null) {
                    return defaultValue;
                }
                Object array = Array.newInstance(type.getComponentType(), Integer.parseInt(length));
                for (int i = 0; i < Array.getLength(array); i++) {
                    Array.set(array, i, value(key + "." + i, type.getComponentType(), null));
                }
                return array;
            }
            String value = fragment.getProperty(key);
            if (value == null) {
                return defaultValue;
            }
            if (type == String.class) {
                return value;
            } else if (type == boolean.class) {
                return Boolean.parseBoolean(value);
            } else if (type == int.class) {
                return Integer.parseInt(value);
            } else if (type == long.class) {
                return Long.parseLong(value);
            } else if (type == double.class) {
                return Double.parseDouble(value);
            } else if (type == float.class) {
                return Float.parseFloat(value);
            } else if (type == short.class) {
                return Short.parseShort(value);
            } else if (type == byte.class) {
                return Byte.parseByte(value);
            } else if (type == char.class) {
                return value.charAt(0);
            } else if (type.isEnum()) {
                return enumValue(type, value);
            } else if (type.isAnnotation()) {
                return annotation(type.asSubclass(Annotation.class), key);
            }
            throw new IllegalStateException("Cannot replay an annotation member of type " + type.getName() + ": " + key);
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static Object enumValue(Class<?> type, String name) {
            return Enum.valueOf((Class) type, name);
        }
    }
}
