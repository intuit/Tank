/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds a tool's JSON Schema for its arguments */
final class Schema {

    private final Map<String, Object> properties = new LinkedHashMap<>();
    private final List<String> required = new ArrayList<>();

    static Schema object() {
        return new Schema();
    }

    Schema string(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "string", "description", description), isRequired);
    }

    Schema integer(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "integer", "description", description), isRequired);
    }

    Schema bool(String name, String description) {
        return add(name, Map.of("type", "boolean", "description", description), false);
    }

    Schema integers(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "array", "items", Map.of("type", "integer"), "description", description), isRequired);
    }

    Schema strings(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "array", "items", Map.of("type", "string"), "description", description), isRequired);
    }

    Schema enumeration(String name, String description, List<String> values) {
        return add(name, Map.of("type", "string", "enum", values, "description", description), false);
    }

    Schema obj(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "object", "description", description), isRequired);
    }

    Schema objects(String name, String description, boolean isRequired) {
        return add(name, Map.of("type", "array", "items", Map.of("type", "object"), "description", description), isRequired);
    }

    private Schema add(String name, Map<String, Object> property, boolean isRequired) {
        properties.put(name, property);
        if (isRequired) {
            required.add(name);
        }
        return this;
    }

    Map<String, Object> build() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        schema.put("additionalProperties", false);
        return schema;
    }
}
