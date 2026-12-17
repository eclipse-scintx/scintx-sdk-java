// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Verify generated models against changed input schemas. */
final class CheckModelsTest {
    private final JsonNode spec;
    private final String models;

    private CheckModelsTest(JsonNode spec, String models) {
        this.spec = spec;
        this.models = models;
    }

    private void reject(JsonNode changed, String message) {
        try {
            CheckModels.checkDocument(changed, models);
        } catch (IllegalArgumentException error) {
            if (error.getMessage().contains(message)) {
                return;
            }
            throw error;
        }
        throw new AssertionError("Expected " + message);
    }

    private void rejectField(String id, String pattern, String replacement, String message) {
        var changed = models.replace(pattern, replacement);
        if (changed.equals(models)) {
            throw new AssertionError("Missing input for " + id);
        }
        new CheckModelsTest(spec, changed).reject(spec, message);
    }

    private void generatedModelFields() {
        CheckModels.checkDocument(spec, models);
        var retryable = "retryable = required(\"retryable\", BOOLEAN);";
        var submission = "static final class Submission extends WireModel {";
        rejectField("required-as-optional", retryable,
                "retryable = optional(\"retryable\", BOOLEAN);", "Requiredness mismatch");
        rejectField("optional-as-required", "optional(\"reason\"", "required(\"reason\"",
                "Requiredness mismatch");
        rejectField("missing-field", retryable, "", "Field count mismatch");
        rejectField("extra-field", retryable, retryable + " extra = optional(\"extra\", TEXT);",
                "Field count mismatch");
        rejectField("duplicate-field", retryable, retryable + "\n            " + retryable,
                "Duplicate field");
        rejectField("duplicate-model", submission, submission + "\n    }\n    " + submission,
                "Duplicate model Submission");
    }

    // schema-version
    private void schemaVersion(String name) {
        var changed = spec.deepCopy();
        var schema = (ObjectNode) changed.at("/components/schemas/" + name);
        var properties = (ObjectNode) schema.get("properties");
        var version = (ObjectNode) properties.get("schemaVersion");
        var message = "Invalid schemaVersion for " + name;
        for (boolean typed : List.of(true, false)) {
            if (typed) {
                version.put("type", "string");
            } else {
                version.remove("type");
            }
            version.put("const", "1");
            CheckModels.checkDocument(changed, models);
            version.put("const", "2");
            reject(changed, message);
            version.put("const", 1);
            reject(changed, message);
            version.remove("const");
            reject(changed, message);
        }
        version.put("const", "1").put("type", "integer");
        reject(changed, message);
        version.remove("type");
        var required = schema.remove("required");
        reject(changed, message);
        var optionalVersion = schema.putArray("required");
        for (var field : required) {
            if (!"schemaVersion".equals(field.textValue())) {
                optionalVersion.add(field);
            }
        }
        reject(changed, message);
        schema.set("required", required);
        properties.remove("schemaVersion");
        reject(changed, message);
    }

    private void probe(String route, String model) {
        var changed = spec.deepCopy();
        var node = (ObjectNode) changed.get("paths");
        var message = "Invalid GET " + route + " 200 application/json response schema";
        for (var key : List.of(route, "get", "responses", "200", "content", "application/json",
                "schema", "properties")) {
            var child = node.remove(key);
            reject(changed, message);
            node.set(key, child);
            node = (ObjectNode) child;
        }
        var operation = (ObjectNode) changed.get("paths").get(route).get("get");
        var id = operation.remove("operationId");
        reject(changed, message);
        operation.put("operationId", "other");
        reject(changed, message);
        operation.set("operationId", id);
        node.putObject("status").put("type", "boolean");
        reject(changed, "Unsupported decoder for " + model + ".status");
    }

    public static void main(String[] args) throws Exception {
        var spec = new ObjectMapper().readTree(Path.of(args[0]).toFile());
        var models = Files.readString(Path.of(args[1]));
        var test = new CheckModelsTest(spec, models);
        test.generatedModelFields();
        for (var name : List.of("Submission", "ProviderReport", "AggregateReport",
                "PolicyReport")) {
            test.schemaVersion(name);
        }
        test.probe("/healthz", "HealthResponse"); // probe-health
        test.probe("/readyz", "ReadyResponse"); // probe-ready
    }
}
