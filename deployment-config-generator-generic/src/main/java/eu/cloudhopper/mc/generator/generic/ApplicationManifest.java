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
import eu.cloudhopper.mc.generator.api.HandlerInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The application manifest ({@code cloudhopper-manifest.json}): a description of the functions
 * of the application that does not depend on the target. It holds the structure only (triggers,
 * resources, bindings), no class names and no configuration values, and contains nothing that
 * changes between two builds of the same code.
 */
final class ApplicationManifest {

    /** The file name, in the root of the generated configuration. */
    static final String FILE_NAME = "cloudhopper-manifest.json";

    /** Raised only for incompatible changes; new fields are compatible. */
    static final int VERSION = 1;

    private final Map<String, Entry> functions = new TreeMap<>();

    private static final class Entry {
        int memory;
        int timeout;
        int minInstances;
        int maxInstances;
        String identity = "";
        final TreeSet<String> triggers = new TreeSet<>();
        final Map<String, String> tables = new TreeMap<>();
        final Map<String, String> buckets = new TreeMap<>();
        final TreeSet<String> publishes = new TreeSet<>();
        final Map<String, Boolean> config = new TreeMap<>();
    }

    private Entry entry(String functionId) {
        return functions.computeIfAbsent(id(functionId), id -> new Entry());
    }

    /** The function ID as in the tags: the {@code @Function} name in lower case. */
    static String id(String functionId) {
        return functionId.toLowerCase(Locale.ROOT);
    }

    void addFunction(HandlerInfo handlerInfo) {
        Entry entry = entry(handlerInfo.getFunctionId());
        entry.memory = handlerInfo.getMemory();
        entry.timeout = handlerInfo.getTimeout();
        entry.minInstances = handlerInfo.getMinInstances();
        entry.maxInstances = handlerInfo.getMaxInstances();
        // as the identity tag: the explicit @Function(identity), empty without one
        entry.identity = handlerInfo.isSharedIdentity() ? handlerInfo.getIdentity() : "";
        handlerInfo.getTables().forEach(table -> entry.tables.merge(table.getName(), table.getAccess(),
                (a, b) -> a.equals(b) ? a : "READ_WRITE"));
        handlerInfo.getBuckets().forEach(bucket -> entry.buckets.merge(bucket.getName(), bucket.getAccess(),
                (a, b) -> a.equals(b) ? a : "READ_WRITE"));
        handlerInfo.getPublishedQueues().forEach(queue -> entry.publishes.add(queue.getName()));
        handlerInfo.getConfigProperties().forEach(property -> entry.config.merge(property.getName(),
                property.isRequired(), Boolean::logicalOr));
    }

    void addHttpTrigger(String functionId, String method, String path) {
        entry(functionId).triggers.add(object(field("type", "http"), field("method", method.toUpperCase(Locale.ROOT)),
                field("path", path)));
    }

    void addScheduledTrigger(String functionId, String expression, String timezone) {
        List<String> fields = new ArrayList<>(List.of(field("type", "schedule"), field("expression", expression)));
        if (timezone != null && !timezone.isBlank()) {
            fields.add(field("timezone", timezone));
        }
        entry(functionId).triggers.add(object(fields.toArray(String[]::new)));
    }

    void addEventTrigger(String functionId, String source, String name) {
        entry(functionId).triggers.add(object(field("type", "event"), field("source", source.toLowerCase(Locale.ROOT)),
                field("name", name)));
    }

    /**
     * @return the manifest as JSON, functions sorted by ID, so that the same code gives the same
     *         file
     */
    String toJson(String project, String projectVersion, String frameworkVersion, String target) {
        StringBuilder json = new StringBuilder("{\n");
        json.append("  \"manifestVersion\": ").append(VERSION).append(",\n");
        json.append("  ").append(field("project", project)).append(",\n");
        json.append("  ").append(field("projectVersion", projectVersion)).append(",\n");
        json.append("  ").append(field("frameworkVersion", frameworkVersion)).append(",\n");
        json.append("  ").append(field("target", target)).append(",\n");
        json.append("  \"functions\": [");
        String separator = "\n";
        for (Map.Entry<String, Entry> function : functions.entrySet()) {
            Entry e = function.getValue();
            json.append(separator).append("    {\n");
            json.append("      ").append(field("id", function.getKey())).append(",\n");
            json.append("      \"memory\": ").append(e.memory).append(",\n");
            json.append("      \"timeout\": ").append(e.timeout).append(",\n");
            json.append("      \"minInstances\": ").append(e.minInstances).append(",\n");
            json.append("      \"maxInstances\": ").append(e.maxInstances).append(",\n");
            json.append("      ").append(field("identity", e.identity)).append(",\n");
            json.append("      \"triggers\": ").append(array(new ArrayList<>(e.triggers))).append(",\n");
            json.append("      \"bindings\": {\n");
            json.append("        \"tables\": ").append(array(accessList(e.tables))).append(",\n");
            json.append("        \"buckets\": ").append(array(accessList(e.buckets))).append(",\n");
            json.append("        \"publishes\": ").append(array(e.publishes.stream().map(ApplicationManifest::string).toList()))
                    .append(",\n");
            List<String> config = new ArrayList<>();
            e.config.forEach((name, required) -> config.add(object(field("name", name), "\"required\": " + required)));
            json.append("        \"config\": ").append(array(config)).append("\n");
            json.append("      }\n");
            json.append("    }");
            separator = ",\n";
        }
        json.append(functions.isEmpty() ? "]\n" : "\n  ]\n");
        return json.append("}\n").toString();
    }

    private static List<String> accessList(Map<String, String> access) {
        List<String> list = new ArrayList<>();
        access.forEach((name, mode) -> list.add(object(field("name", name), field("access", access(mode)))));
        return list;
    }

    /** {@code READ}, {@code WRITE}, {@code READ_WRITE} as {@code read}, {@code write}, {@code readwrite}. */
    static String access(String mode) {
        return mode == null ? "read" : mode.replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static String array(List<String> values) {
        return values.isEmpty() ? "[]" : "[ " + String.join(", ", values) + " ]";
    }

    private static String object(String... fields) {
        return "{ " + String.join(", ", fields) + " }";
    }

    private static String field(String name, String value) {
        return string(name) + ": " + string(value);
    }

    static String string(String value) {
        String text = value == null ? "" : value;
        StringBuilder json = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        return json.append('"').toString();
    }
}
