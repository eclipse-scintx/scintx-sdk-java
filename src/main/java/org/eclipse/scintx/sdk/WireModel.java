// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Strict JSON decoding for generated response models. Preserve unknown fields
 * in raw.
 */
abstract class WireModel {
    @FunctionalInterface
    interface Decoder<T> {
        T read(JsonNode node) throws ProtocolException;
    }

    static final Decoder<String> TEXT = scalar(JsonNode::isTextual, JsonNode::textValue);
    static final Decoder<BigInteger> INTEGER = scalar(JsonNode::isIntegralNumber,
            JsonNode::bigIntegerValue);
    static final Decoder<Boolean> BOOLEAN = scalar(JsonNode::isBoolean, JsonNode::booleanValue);
    static final Decoder<JsonNode> OBJECT = scalar(JsonNode::isObject, Function.identity());

    final JsonNode raw;

    WireModel(JsonNode raw) throws ProtocolException {
        this.raw = OBJECT.read(raw);
    }

    final <T> T required(String name, Decoder<T> decoder) throws ProtocolException {
        var value = raw.get(name);
        if (value == null) {
            throw new ProtocolException("Missing required field " + name);
        }
        // The generator exposes const-only schemas as AnyType in OpenAPI 3.1.
        if (name.equals("schemaVersion") && !"1".equals(value.textValue())) {
            throw new ProtocolException("Unsupported schemaVersion");
        }
        return decoder.read(value);
    }

    final <T> T optional(String name, Decoder<T> decoder) throws ProtocolException {
        return raw.has(name) ? decoder.read(raw.get(name)) : null;
    }

    private static <T> Decoder<T> scalar(Predicate<JsonNode> accepts, Function<JsonNode, T> read) {
        return value -> {
            if (!accepts.test(value)) {
                throw new ProtocolException("Unexpected field type in gateway response");
            }
            return read.apply(value);
        };
    }

    static <T> Decoder<T> nullable(Decoder<T> decode) {
        return value -> value.isNull() ? null : decode.read(value);
    }

    static <T> Decoder<List<T>> array(Decoder<T> decode) {
        return value -> {
            if (!value.isArray()) {
                throw new ProtocolException("Expected array in gateway response");
            }
            var items = new ArrayList<T>(value.size());
            for (JsonNode item : value) {
                items.add(decode.read(item));
            }
            return List.copyOf(items);
        };
    }

    static <T> Decoder<Map<String, T>> map(Decoder<T> decode) {
        return value -> {
            var items = new LinkedHashMap<String, T>();
            for (var entry : OBJECT.read(value).properties()) {
                items.put(entry.getKey(), decode.read(entry.getValue()));
            }
            return Map.copyOf(items);
        };
    }
}
