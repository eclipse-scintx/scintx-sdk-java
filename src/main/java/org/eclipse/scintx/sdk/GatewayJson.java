// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Strict gateway JSON settings are independent of the public convenience
 * mapper.
 */
final class GatewayJson {
    private static final ObjectMapper WIRE_JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private GatewayJson() {
    }

    static ObjectMapper consumerMapper() {
        return WIRE_JSON.copy();
    }

    /** Validate the same private copy that all of the parsed views will read. */
    static JsonNode savedCopy(JsonNode saved) throws ProtocolException {
        JsonNode copy = Objects.requireNonNull(saved, "saved").deepCopy();
        requireFinite(copy);
        return copy;
    }

    static void requireFinite(JsonNode value) throws ProtocolException {
        if (value == null) {
            return;
        }
        // Jackson value nodes can retain mutable Java objects outside the JSON model.
        if (value.isBinary() || value.isPojo() || value.isMissingNode()) {
            throw new ProtocolException("Expected a JSON value");
        }
        if (value.isFloatingPointNumber() && !Double.isFinite(value.doubleValue())) {
            throw new ProtocolException("Non-finite number in gateway response");
        }
        for (var child : value) {
            requireFinite(child);
        }
    }

    private static JsonNode object(byte[] body) {
        try {
            // Jackson's byte[] overload also accepts UTF-16 and UTF-32.
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body));
            var parsed = WIRE_JSON.readTree(text.toString());
            requireFinite(parsed);
            return parsed != null && parsed.isObject() ? parsed : null;
        } catch (IOException ignored) {
            // Do not repeat raw response text in diagnostics.
            return null;
        }
    }

    static byte[] encode(JsonNode document) throws IOException {
        return WIRE_JSON.writeValueAsBytes(document);
    }

    static JsonNode problem(HttpResponse<byte[]> response) {
        // LimitedBody discards oversized diagnostics instead of exposing a prefix.
        var body = response.body();
        var parsed = object(body);
        if (parsed != null && parsed.path("title").isTextual()) {
            return parsed;
        }
        var fallback = WIRE_JSON.createObjectNode().put("title", Constants.DEFAULT_PROBLEM_TITLE)
                .put("status", response.statusCode());
        if (body.length != 0) {
            try {
                var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body));
                fallback.put("detail", text.toString());
            } catch (java.nio.charset.CharacterCodingException ignored) {
                // Undecodable bytes have no UTF-8 diagnostic text.
            }
        }
        return fallback;
    }

    static JsonNode parse(HttpResponse<byte[]> response, int expected) throws ProtocolException {
        if (response.statusCode() != expected) {
            throw new ProtocolException(
                    "Expected HTTP " + expected + ", received " + response.statusCode());
        }
        var parsed = object(response.body());
        if (parsed == null) {
            throw new ProtocolException("Gateway response must be a JSON object");
        }
        return parsed;
    }

    static <T> Map<String, T> fields(JsonNode object, Function<JsonNode, T> wrap) {
        var values = new LinkedHashMap<String, T>();
        object.fields().forEachRemaining(
                entry -> values.put(entry.getKey(), wrap.apply(entry.getValue())));
        return java.util.Collections.unmodifiableMap(values);
    }

    static <T> List<T> items(JsonNode array, Function<JsonNode, T> wrap) {
        var results = new ArrayList<T>(array.size());
        array.forEach(node -> results.add(wrap.apply(node)));
        return List.copyOf(results);
    }
}
