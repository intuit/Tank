/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Compact views of script steps, and diffs between two step lists, to keep tool results small enough for a model's
 * context. Steps are matched by uuid.
 */
public final class Steps {

    /** Step fields that change on every save and say nothing about what a step does */
    private static final Set<String> IGNORED = Set.of("created", "modified", "stepIndex");
    private static final int VALUE_MAX = 300;

    private Steps() {
    }

    /** One line of facts per step: number, uuid, type, method, url or label, onFail */
    public static ArrayNode summarize(JsonNode steps, JsonMapper mapper, int from, int to) {
        ArrayNode out = mapper.createArrayNode();
        for (int i = Math.max(1, from); i <= Math.min(steps.size(), to); i++) {
            JsonNode step = steps.get(i - 1);
            ObjectNode line = out.addObject();
            line.put("n", i);
            copy(step, line, "uuid", "type", "method");
            String target = text(step, "url");
            line.put("target", target != null ? target : text(step, "label"));
            copy(step, line, "onFail", "comments");
        }
        return out;
    }

    /** The steps numbered from..to (1-based, inclusive), unchanged */
    public static ArrayNode range(JsonNode steps, JsonMapper mapper, int from, int to) {
        ArrayNode out = mapper.createArrayNode();
        for (int i = Math.max(1, from); i <= Math.min(steps.size(), to); i++) {
            out.add(steps.get(i - 1));
        }
        return out;
    }

    /**
     * @return {changed: n, added: [...], removed: [...], modified: [{n, uuid, target, changes: {path: {before, after}}}]}
     */
    public static ObjectNode diff(JsonNode before, JsonNode after, JsonMapper mapper) {
        Map<String, JsonNode> old = byUuid(before);
        Map<String, Integer> oldPosition = positions(before);
        Map<String, JsonNode> updated = byUuid(after);
        ObjectNode result = mapper.createObjectNode();
        ArrayNode added = mapper.createArrayNode();
        ArrayNode removed = mapper.createArrayNode();
        ArrayNode modified = mapper.createArrayNode();

        int position = 0;
        for (JsonNode step : after) {
            position++;
            String uuid = text(step, "uuid");
            JsonNode previous = uuid == null ? null : old.get(uuid);
            if (previous == null) {
                ObjectNode entry = added.addObject();
                entry.put("n", position);
                entry.set("step", step);
                continue;
            }
            Map<String, JsonNode[]> changes = new LinkedHashMap<>();
            compare("", previous, step, changes);
            Integer oldN = oldPosition.get(uuid);
            if (!changes.isEmpty() || (oldN != null && oldN != position)) {
                ObjectNode entry = modified.addObject();
                entry.put("n", position);
                if (oldN != null && oldN != position) {
                    entry.put("movedFrom", oldN);
                }
                entry.put("uuid", uuid);
                entry.put("target", Objects.requireNonNullElse(text(step, "url"), String.valueOf(text(step, "label"))));
                ObjectNode changeNode = entry.putObject("changes");
                changes.forEach((path, values) -> {
                    ObjectNode c = changeNode.putObject(path);
                    c.set("before", shorten(values[0], mapper));
                    c.set("after", shorten(values[1], mapper));
                });
            }
        }
        for (Map.Entry<String, JsonNode> entry : old.entrySet()) {
            if (!updated.containsKey(entry.getKey())) {
                ObjectNode r = removed.addObject();
                r.put("n", oldPosition.get(entry.getKey()));
                r.put("uuid", entry.getKey());
                JsonNode step = entry.getValue();
                r.put("target", Objects.requireNonNullElse(text(step, "url"), String.valueOf(text(step, "label"))));
            }
        }
        result.put("stepsBefore", before.size());
        result.put("stepsAfter", after.size());
        result.put("changedSteps", added.size() + removed.size() + modified.size());
        result.set("added", added);
        result.set("removed", removed);
        result.set("modified", modified);
        return result;
    }

    private static void compare(String path, JsonNode a, JsonNode b, Map<String, JsonNode[]> changes) {
        if (Objects.equals(a, b)) {
            return;
        }
        if (a != null && b != null && a.isObject() && b.isObject()) {
            Set<String> names = new LinkedHashSet<>();
            a.propertyNames().forEach(names::add);
            b.propertyNames().forEach(names::add);
            for (String name : names) {
                if (path.isEmpty() && IGNORED.contains(name)) {
                    continue;
                }
                compare(path.isEmpty() ? name : path + "." + name, a.get(name), b.get(name), changes);
            }
            return;
        }
        if (a != null && b != null && a.isArray() && b.isArray() && isKeyValueList(a) && isKeyValueList(b)) {
            // headers, cookies, post data and query strings: compare as key -> value
            Map<String, JsonNode> ka = keyed(a);
            Map<String, JsonNode> kb = keyed(b);
            Set<String> keys = new LinkedHashSet<>(ka.keySet());
            keys.addAll(kb.keySet());
            for (String key : keys) {
                compare(path + "[" + key + "]", ka.get(key), kb.get(key), changes);
            }
            return;
        }
        if (isEmpty(a) && isEmpty(b)) {
            return;
        }
        changes.put(path, new JsonNode[] { a, b });
    }

    private static boolean isEmpty(JsonNode node) {
        return node == null || node.isNull() || (node.isContainer() && node.isEmpty());
    }

    private static boolean isKeyValueList(JsonNode array) {
        for (JsonNode item : array) {
            if (!item.isObject() || !item.has("key")) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, JsonNode> keyed(JsonNode array) {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (JsonNode item : array) {
            String key = String.valueOf(text(item, "key"));
            int count = seen.merge(key, 1, Integer::sum);
            // a key can repeat (two cookies, a header set twice); number the repeats
            JsonNode value = item.has("value") ? item.get("value") : item;
            map.put(count == 1 ? key : key + "#" + count, value);
        }
        return map;
    }

    private static JsonNode shorten(JsonNode node, JsonMapper mapper) {
        if (node == null) {
            return mapper.nullNode();
        }
        String text = node.isString() ? node.asString() : node.toString();
        if (text.length() <= VALUE_MAX) {
            return node;
        }
        return mapper.getNodeFactory().stringNode(TankApi.abbreviate(text, VALUE_MAX));
    }

    private static Map<String, JsonNode> byUuid(JsonNode steps) {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        for (JsonNode step : steps) {
            String uuid = text(step, "uuid");
            if (uuid != null) {
                map.put(uuid, step);
            }
        }
        return map;
    }

    private static Map<String, Integer> positions(JsonNode steps) {
        Map<String, Integer> map = new LinkedHashMap<>();
        int n = 0;
        for (JsonNode step : steps) {
            n++;
            String uuid = text(step, "uuid");
            if (uuid != null) {
                map.put(uuid, n);
            }
        }
        return map;
    }

    /** Applies edits to a step list: set fields on steps, delete steps, insert steps */
    public static ArrayNode edit(JsonNode steps, JsonNode set, JsonNode delete, JsonNode insert, JsonMapper mapper) {
        Map<String, JsonNode> updates = new LinkedHashMap<>();
        if (set != null) {
            for (JsonNode change : set) {
                String uuid = text(change, "uuid");
                if (uuid == null || !change.path("fields").isObject()) {
                    throw new IllegalArgumentException("Each set entry needs a uuid and a fields object");
                }
                updates.put(uuid, change.get("fields"));
            }
        }
        Set<String> deletes = new LinkedHashSet<>();
        if (delete != null) {
            delete.forEach(d -> deletes.add(d.asString()));
        }
        Set<String> known = byUuid(steps).keySet();
        List<String> unknown = new ArrayList<>();
        updates.keySet().stream().filter(u -> !known.contains(u)).forEach(unknown::add);
        deletes.stream().filter(u -> !known.contains(u)).forEach(unknown::add);

        Map<String, List<JsonNode>> insertAfter = new LinkedHashMap<>();
        if (insert != null) {
            for (JsonNode entry : insert) {
                String after = entry.path("afterUuid").isString() ? entry.get("afterUuid").asString() : "";
                if (!after.isEmpty() && !known.contains(after)) {
                    unknown.add(after);
                }
                if (!entry.path("step").isObject()) {
                    throw new IllegalArgumentException("Each insert entry needs a step object");
                }
                insertAfter.computeIfAbsent(after, k -> new ArrayList<>()).add(entry.get("step"));
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("No step with uuid " + unknown + " in the script");
        }

        ArrayNode out = mapper.createArrayNode();
        insertAfter.getOrDefault("", List.of()).forEach(out::add);
        for (JsonNode step : steps) {
            String uuid = text(step, "uuid");
            if (!deletes.contains(uuid)) {
                JsonNode fields = updates.get(uuid);
                if (fields != null) {
                    ObjectNode copy = ((ObjectNode) step).deepCopy();
                    for (Iterator<Map.Entry<String, JsonNode>> it = fields.properties().iterator(); it.hasNext();) {
                        Map.Entry<String, JsonNode> field = it.next();
                        if ("uuid".equals(field.getKey())) {
                            continue;
                        }
                        copy.set(field.getKey(), field.getValue());
                    }
                    out.add(copy);
                } else {
                    out.add(step);
                }
            }
            if (uuid != null) {
                insertAfter.getOrDefault(uuid, List.of()).forEach(out::add);
            }
        }
        return out;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static void copy(JsonNode from, ObjectNode to, String... fields) {
        for (String field : fields) {
            JsonNode value = from.get(field);
            if (value != null && !value.isNull() && !(value.isString() && value.asString().isEmpty())) {
                to.set(field, value);
            }
        }
    }
}
