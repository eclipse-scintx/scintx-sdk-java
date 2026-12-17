// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Check the actual generated decoder calls against the response schemas. Runs
 * in Java source-file mode using the pinned generator's Jackson classes.
 */
final class CheckModels {
    // The client builds request bodies and handles HTTP problems separately.
    private static final Set<String> HANDWRITTEN = Set.of("SubmissionCreate", "ProblemDetails");
    private static final Set<String> VERSIONED = Set.of("Submission", "ProviderReport",
            "AggregateReport", "PolicyReport");
    private static final String RESPONSE_SCHEMA = "/responses/200/content/application~1json/schema";
    private static final Pattern MODEL = Pattern.compile(
            "static final class (\\w+) extends WireModel \\{(.*?)\\n    \\}", Pattern.DOTALL);
    private static final Pattern FIELD = Pattern
            .compile("= (required|optional)\\(\"([^\"]+)\", ([^;]+)\\);");
    private record Field(boolean required, String decoder) {
    }

    private final Map<String, Map<String, Field>> models = new HashMap<>();

    private CheckModels(String output) {
        var model = MODEL.matcher(output);
        while (model.find()) {
            var fields = new HashMap<String, Field>();
            var field = FIELD.matcher(model.group(2));
            while (field.find()) {
                String name = field.group(2);
                var binding = new Field("required".equals(field.group(1)), field.group(3));
                if (fields.putIfAbsent(name, binding) != null) {
                    throw new IllegalArgumentException(
                            "Duplicate field " + model.group(1) + "." + name);
                }
            }
            if (models.putIfAbsent(model.group(1), fields) != null) {
                throw new IllegalArgumentException("Duplicate model " + model.group(1));
            }
        }
    }

    private static Set<String> requiredFields(JsonNode schema) {
        var required = new HashSet<String>();
        schema.path("required").forEach(field -> required.add(field.textValue()));
        return required;
    }

    private static void checkSchemaVersions(JsonNode schemas) {
        // The runtime accepts only "1" for both typed and untyped constants.
        for (var name : VERSIONED) {
            var schema = schemas.path(name);
            var version = schema.at("/properties/schemaVersion");
            if (!"1".equals(version.path("const").textValue())
                    || (version.has("type") && !"string".equals(version.get("type").textValue()))
                    || !schema.path("required").isArray()
                    || !requiredFields(schema).contains("schemaVersion")) {
                throw new IllegalArgumentException("Invalid schemaVersion for " + name
                        + ": expected required string constant \"1\"");
            }
        }
    }

    private void checkModel(String name, JsonNode schema) {
        var fields = models.get(name);
        if (fields == null || !schema.path("properties").isObject()) {
            throw new IllegalArgumentException("Unmapped response model " + name);
        }
        var properties = schema.required("properties");
        if (fields.size() != properties.size()) {
            throw new IllegalArgumentException("Field count mismatch for " + name);
        }
        var required = requiredFields(schema);
        properties.fieldNames().forEachRemaining(field -> {
            var binding = fields.get(field);
            if (binding == null || !supports(properties.required(field), binding.decoder())) {
                throw new IllegalArgumentException("Unsupported decoder for " + name + "." + field);
            }
            if (binding.required() != required.contains(field)) {
                throw new IllegalArgumentException(
                        "Requiredness mismatch for " + name + "." + field);
            }
        });
    }

    private boolean supports(JsonNode schema, String decoder) {
        if (schema.has("oneOf") || schema.has("allOf") || schema.has("anyOf")) {
            return false;
        }
        if (schema.has("$ref")) {
            String ref = schema.required("$ref").asText();
            return ref.startsWith("#/components/schemas/")
                    && decoder.equals(ref.substring(ref.lastIndexOf('/') + 1) + "::new");
        }
        var type = schema.path("type");
        if (type.isArray()) {
            return nullableString(type, decoder);
        }
        if (type.isMissingNode() && "1".equals(schema.path("const").textValue())) {
            return decoder.equals("TEXT");
        }
        return switch (type.asText()) {
            case "string" -> decoder.equals("TEXT");
            case "integer" -> decoder.equals("INTEGER");
            case "boolean" -> decoder.equals("BOOLEAN");
            case "object" -> object(schema, decoder);
            case "array" -> decoder.startsWith("array(") && decoder.endsWith(")") && supports(
                    schema.required("items"), decoder.substring(6, decoder.length() - 1));
            default -> false;
        };
    }

    private static boolean nullableString(JsonNode type, String decoder) {
        return type.size() == 2 && type.get(0).asText().equals("string")
                && type.get(1).asText().equals("null") && decoder.equals("nullable(TEXT)");
    }

    private boolean object(JsonNode schema, String decoder) {
        if (schema.has("properties")) {
            if (!decoder.endsWith("::new")) {
                return false;
            }
            checkModel(decoder.substring(0, decoder.length() - 5), schema);
            return true;
        }
        if (schema.path("additionalProperties").isObject()) {
            return decoder.startsWith("map(") && decoder.endsWith(")")
                    && supports(schema.required("additionalProperties"),
                            decoder.substring(4, decoder.length() - 1));
        }
        return decoder.equals("OBJECT");
    }

    private static void checkProbe(JsonNode paths, String route, String id) {
        var operation = paths.path(route).path("get");
        var schema = operation.at(RESPONSE_SCHEMA);
        if (!id.equals(operation.path("operationId").textValue())
                || !"object".equals(schema.path("type").textValue())
                || !schema.path("properties").isObject() || schema.path("properties").isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid GET " + route + " 200 application/json response schema");
        }
    }

    static void checkDocument(JsonNode spec, String output) {
        var schemas = spec.required("components").required("schemas");
        checkSchemaVersions(schemas);
        var bindings = new CheckModels(output);
        schemas.fieldNames().forEachRemaining(name -> {
            if (!HANDWRITTEN.contains(name)) {
                bindings.checkModel(name, schemas.required(name));
            }
        });
        var paths = spec.path("paths");
        checkProbe(paths, "/healthz", "health");
        checkProbe(paths, "/readyz", "ready");
        for (var path : paths) {
            var operation = path.path("get");
            var response = operation.at(RESPONSE_SCHEMA);
            if (response.has("properties")) {
                var id = operation.required("operationId").asText();
                bindings.checkModel(
                        Character.toUpperCase(id.charAt(0)) + id.substring(1) + "Response",
                        response);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var spec = new ObjectMapper().readTree(Path.of(args[0]).toFile());
        checkDocument(spec, Files.readString(Path.of(args[1])));
    }
}
