/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.intuit.tank.mcp.TankApi.TankApiException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tools the MCP server offers, each a thin wrapper over the Tank /v2 API. Tools that change a script save a
 * snapshot of it first and return the snapshot's path, so restore_script_snapshot can undo the change.
 */
public class TankTools {

    /** A tool: its name, description, argument schema, hints, and handler */
    public record ToolDef(String name, String description, Map<String, Object> inputSchema, boolean readOnly,
            boolean destructive, Handler handler) {
    }

    @FunctionalInterface
    public interface Handler {
        JsonNode call(JsonNode args) throws Exception;
    }

    /** The outcome of a call: JSON for the model, or an error message */
    public record Result(JsonNode json, String error) {
        public boolean isError() {
            return error != null;
        }
    }

    private static final int DEFAULT_SUMMARY_STEPS = 500;
    private static final int DEFAULT_FULL_STEPS = 25;

    private final TankApi api;
    private final SnapshotStore snapshots;
    private final Path downloads;
    private final JsonMapper mapper;
    private final Map<String, ToolDef> tools = new LinkedHashMap<>();

    public TankTools(TankApi api, SnapshotStore snapshots, Path downloads, JsonMapper mapper) {
        this.api = api;
        this.snapshots = snapshots;
        this.downloads = downloads;
        this.mapper = mapper;
        registerDiscovery();
        registerScripts();
        registerStepOperations();
        registerFilters();
    }

    public List<ToolDef> tools() {
        return new ArrayList<>(tools.values());
    }

    /** Runs a tool; failures become an error result the model can act on, not an exception */
    public Result call(String name, JsonNode args) {
        ToolDef tool = tools.get(name);
        if (tool == null) {
            return new Result(null, "Unknown tool " + name);
        }
        try {
            return new Result(tool.handler().call(args == null || args.isNull() ? mapper.createObjectNode() : args), null);
        } catch (TankApiException e) {
            String hint = switch (e.status()) {
                case 409 -> " The script or filter changed since it was read: read it again and retry.";
                case 401 -> " Check TANK_TOKEN: it must be a valid user API token.";
                case 403 -> " The token's user may not do this.";
                case 0 -> " Check TANK_URL and that this machine can reach Tank.";
                default -> "";
            };
            String message = e.getMessage();
            return new Result(null, hint.isEmpty() || message.endsWith(".") ? message + hint : message + "." + hint);
        } catch (IllegalArgumentException e) {
            return new Result(null, e.getMessage());
        } catch (Exception e) {
            return new Result(null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void add(String name, String description, Schema schema, boolean readOnly, boolean destructive, Handler handler) {
        tools.put(name, new ToolDef(name, description, schema.build(), readOnly, destructive, handler));
    }

    // ---------------------------------------------------------------- discovery

    private void registerDiscovery() {
        add("list_projects", "Lists Tank projects, newest first, as {content, totalElements, ...}. query matches text in "
                + "the name, product or comments; filter the results for an exact name yourself.",
                Schema.object().string("query", "Text the name, product or comments contain", false)
                        .integer("page", "Zero-based page (default 0)", false)
                        .integer("size", "Page size, 1 to 200 (default 50)", false),
                true, false, args -> api.getJson(TankApi.path("/v2/projects", paged(args))));

        add("get_project", "Returns a project with its variables, test plans and script groups.",
                Schema.object().integer("project_id", "Project id", true),
                true, false, args -> api.getJson("/v2/projects/" + requireInt(args, "project_id")));

        add("list_scripts", "Lists Tank scripts one page at a time, as {content, totalElements, ...}. query matches text in "
                + "the name, product or comments.",
                Schema.object().string("query", "Text the name, product or comments contain", false)
                        .integer("page", "Zero-based page (default 0)", false)
                        .integer("size", "Page size, 1 to 200 (default 50)", false),
                true, false, args -> api.getJson(TankApi.path("/v2/scripts", paged(args))));
    }

    private Map<String, Object> paged(JsonNode args) {
        Map<String, Object> q = TankApi.query();
        q.put("page", optInt(args, "page", 0));
        q.put("size", optInt(args, "size", 50));
        q.put("q", optText(args, "query"));
        return q;
    }

    // ---------------------------------------------------------------- scripts

    private void registerScripts() {
        add("get_script_steps", "Reads a script. view=summary (default) gives one line per step: n (1-based step "
                + "number), uuid, type, method, target (url or label), onFail. view=full gives every field of steps "
                + "from..to (default 25 steps from 'from'). Always returns modified, which edit_script_steps can use to "
                + "detect concurrent changes. Recorded responses are left out; read one with get_step_response.",
                Schema.object().integer("script_id", "Script id", true)
                        .enumeration("view", "summary (default) or full", List.of("summary", "full"))
                        .integer("from", "First step number, 1-based (default 1)", false)
                        .integer("to", "Last step number, inclusive", false),
                true, false, args -> {
                    int id = requireInt(args, "script_id");
                    JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
                    JsonNode steps = doc.path("steps");
                    boolean full = "full".equals(optText(args, "view"));
                    int from = optInt(args, "from", 1);
                    int to = optInt(args, "to", from - 1 + (full ? DEFAULT_FULL_STEPS : DEFAULT_SUMMARY_STEPS));
                    ObjectNode out = mapper.createObjectNode();
                    for (String field : List.of("id", "name", "productName", "comments", "owner", "modified", "permissions")) {
                        if (doc.has(field)) {
                            out.set(field, doc.get(field));
                        }
                    }
                    out.put("stepCount", steps.size());
                    out.put("from", from);
                    out.put("to", Math.min(to, steps.size()));
                    out.set("steps", full ? Steps.range(steps, mapper, from, to) : Steps.summarize(steps, mapper, from, to));
                    return out;
                });

        add("get_step_response", "Returns the response recorded for a step (its body as text), for finding values to "
                + "extract into variables.",
                Schema.object().integer("script_id", "Script id", true)
                        .string("step_uuid", "The step's uuid", true)
                        .integer("max_chars", "Truncate longer responses (default 20000)", false),
                true, false, args -> {
                    String body = api.getText("/v2/scripts/" + requireInt(args, "script_id") + "/steps/"
                            + requireText(args, "step_uuid") + "/response");
                    return mapper.getNodeFactory().stringNode(TankApi.abbreviate(body, optInt(args, "max_chars", 20000)));
                });

        add("download_script", "Saves a script to a local file and returns its path. format=tank (default) is the Tank "
                + "XML script; format=harness is the agent's harness XML, which the headless debugger's --script-file "
                + "replays.",
                Schema.object().integer("script_id", "Script id", true)
                        .enumeration("format", "tank (default) or harness", List.of("tank", "harness")),
                true, false, args -> {
                    int id = requireInt(args, "script_id");
                    boolean harness = "harness".equals(optText(args, "format"));
                    String xml = api.getText((harness ? "/v2/scripts/harness/download/" : "/v2/scripts/download/") + id);
                    Files.createDirectories(downloads);
                    Path file = downloads.resolve("script-" + id + (harness ? "_H" : "_TS") + ".xml");
                    Files.writeString(file, xml);
                    ObjectNode out = mapper.createObjectNode();
                    out.put("path", file.toString());
                    out.put("bytes", Files.size(file));
                    return out;
                });

        add("edit_script_steps", "Changes a saved script's steps in place and saves it. set: [{uuid, fields: {name: "
                + "value}}] replaces those fields of a step (a list field such as requestheaders is replaced whole); "
                + "delete: [uuid]; insert: [{afterUuid, step}], with afterUuid empty to insert at the start. Pass the "
                + "modified value from get_script_steps to refuse the save if someone changed the script since. A "
                + "snapshot is saved first; the result has its path and a diff of what changed.",
                Schema.object().integer("script_id", "Script id", true)
                        .objects("set", "[{uuid, fields}] field values to set on steps", false)
                        .strings("delete", "uuids of steps to delete", false)
                        .objects("insert", "[{afterUuid, step}] steps to insert", false)
                        .string("modified", "The modified value read earlier; the save is refused if it differs", false),
                false, true, args -> {
                    int id = requireInt(args, "script_id");
                    JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
                    String expected = optText(args, "modified");
                    if (expected != null && !expected.equals(doc.path("modified").asString())) {
                        throw new TankApiException(409, "Script " + id + " was modified at " + doc.path("modified").asString()
                                + ", after the " + expected + " you read.");
                    }
                    ArrayNode edited = Steps.edit(doc.path("steps"), args.get("set"), args.get("delete"), args.get("insert"), mapper);
                    return save(id, doc, edited, "edit");
                });

        add("restore_script_snapshot", "Puts a script back as a snapshot recorded it. The current version is snapshotted "
                + "first, so a restore can itself be undone.",
                Schema.object().string("snapshot_path", "A path a previous tool returned as snapshot", true),
                false, true, args -> {
                    JsonNode saved = snapshots.load(Path.of(requireText(args, "snapshot_path")));
                    int id = saved.path("id").asInt();
                    JsonNode current = api.getJson("/v2/scripts/" + id + "/steps");
                    return save(id, current, saved.path("steps"), "restore");
                });

        add("copy_script", "Copies a script under a new name, owned by you. Use it to experiment without touching the "
                + "original.",
                Schema.object().integer("script_id", "Script id to copy", true)
                        .string("name", "Name of the copy", true),
                false, false, args -> api.postJson("/v2/scripts/" + requireInt(args, "script_id") + "/copy",
                        Map.of("name", requireText(args, "name"))));

        add("import_recording", "Creates a script from a recording on this machine: a HAR saved from a browser's developer "
                + "tools, or a Tank Proxy XML recording. filter_ids are applied in order as it is imported. With "
                + "overwrite_script_id, that script's steps are replaced (it is snapshotted first).",
                Schema.object().string("file_path", "Absolute path of the .har or proxy .xml file", true)
                        .string("name", "Script name", false)
                        .string("product_name", "Script product", false)
                        .integers("filter_ids", "Filters to apply, in order", false)
                        .integer("overwrite_script_id", "Replace this script's steps instead of creating one", false),
                false, false, args -> {
                    Path file = Path.of(requireText(args, "file_path"));
                    if (!Files.isRegularFile(file)) {
                        throw new IllegalArgumentException("No such file: " + file);
                    }
                    Integer overwrite = args.hasNonNull("overwrite_script_id") ? args.get("overwrite_script_id").asInt() : null;
                    Path snapshot = null;
                    if (overwrite != null) {
                        snapshot = snapshots.save(overwrite, api.getJson("/v2/scripts/" + overwrite + "/steps"), "before-import");
                    }
                    Map<String, Object> q = TankApi.query();
                    q.put("recording", "");
                    q.put("id", overwrite);
                    q.put("name", optText(args, "name"));
                    q.put("productName", optText(args, "product_name"));
                    q.put("filterIds", ints(args.get("filter_ids")));
                    JsonNode created = api.postFile(TankApi.path("/v2/scripts", q), file);
                    ObjectNode out = mapper.createObjectNode();
                    out.set("created", created);
                    if (snapshot != null) {
                        out.put("snapshot", snapshot.toString());
                    }
                    return out;
                });
    }

    // ---------------------------------------------------------------- step operations (nothing is saved)

    private static final String SECTIONS = "Parts of each step to search: search (everything, the default), "
            + "searchRequest (every request part), url, host, simplePath, protocol, method, name, mimeType, "
            + "queryStringKey, queryStringValue, requestHeaderKey, requestHeaderValue, requestCookieKey, "
            + "requestCookieValue, postDataKey, postDataValue, responseHeaderKey, responseHeaderValue, "
            + "responseCookieKey, responseCookieValue, responseContent, variableKey, variableValue";

    private void registerStepOperations() {
        add("search_steps", "Finds steps whose parts match query. * matches any text; every other character is literal; "
                + "case is ignored; the whole value must match (use *token* to find a value containing token). Returns "
                + "[{uuid, position, section, key, value}].",
                Schema.object().integer("script_id", "Script id", true)
                        .string("query", "Text to match", true)
                        .strings("sections", SECTIONS, false),
                true, false, args -> {
                    JsonNode doc = api.getJson("/v2/scripts/" + requireInt(args, "script_id") + "/steps");
                    ObjectNode body = mapper.createObjectNode();
                    body.set("steps", doc.path("steps"));
                    body.put("query", requireText(args, "query"));
                    body.set("sections", sections(args));
                    return api.postJson("/v2/scripts/steps/search", body);
                });

        add("replace_in_steps", "Replaces every matching key or value (matched as search_steps does) with replacement. "
                + "Without save it only previews: the result is a diff. With save=true the script is snapshotted and "
                + "saved.",
                Schema.object().integer("script_id", "Script id", true)
                        .string("query", "Text to match, as search_steps", true)
                        .string("replacement", "The new key or value", true)
                        .strings("sections", SECTIONS, false)
                        .enumeration("mode", "VALUE (default) or KEY", List.of("VALUE", "KEY"))
                        .strings("uuids", "Only replace in these steps", false)
                        .bool("save", "Save the result (default false: preview only)"),
                false, true, args -> {
                    int id = requireInt(args, "script_id");
                    JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
                    ObjectNode body = mapper.createObjectNode();
                    body.set("steps", doc.path("steps"));
                    body.put("query", requireText(args, "query"));
                    body.put("replacement", requireText(args, "replacement"));
                    body.set("sections", sections(args));
                    body.put("mode", optText(args, "mode"));
                    body.set("uuids", args.get("uuids"));
                    JsonNode draft = api.postJson("/v2/scripts/steps/replace", body);
                    return previewOrSave(id, doc, draft.path("steps"), args.path("save").asBoolean(false), "replace");
                });

        add("preview_filters", "Shows what filters would change in a script, without saving: a diff of added, removed "
                + "and modified steps.",
                Schema.object().integer("script_id", "Script id", true)
                        .integers("filter_ids", "Filters to apply, in order", true),
                true, false, args -> {
                    int id = requireInt(args, "script_id");
                    JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
                    ObjectNode body = mapper.createObjectNode();
                    body.set("steps", doc.path("steps"));
                    body.set("filterIds", args.get("filter_ids"));
                    JsonNode draft = api.postJson("/v2/scripts/steps/apply-filters", body);
                    return previewOrSave(id, doc, draft.path("steps"), false, "filters");
                });

        add("validate_script", "Checks a script the way the script editor does: variables used but never set "
                + "(orphanedVariables), set but never used (superfluousVariables), data files, and warnings.",
                Schema.object().integer("script_id", "Script id", true),
                true, false, args -> {
                    JsonNode doc = api.getJson("/v2/scripts/" + requireInt(args, "script_id") + "/steps");
                    ObjectNode body = mapper.createObjectNode();
                    body.set("name", doc.path("name"));
                    body.set("steps", doc.path("steps"));
                    JsonNode result = api.postJson("/v2/scripts/steps/validate", body);
                    if (result.isObject()) {
                        ((ObjectNode) result).remove("detailsHtml"); // the same findings, as HTML for the browser
                    }
                    return result;
                });
    }

    // ---------------------------------------------------------------- filters

    private static final String FILTER_SHAPE = "{name, productName, allConditionsMustPass, conditions: [{scope, "
            + "condition, value}], actions: [{action: remove|replace|add, scope, key, value}]}";

    private void registerFilters() {
        add("list_filters", "Lists every script filter.", Schema.object(), true, false,
                args -> api.getJson("/v2/filters"));

        add("get_filter", "Returns a filter with its conditions and actions.",
                Schema.object().integer("filter_id", "Filter id", true),
                true, false, args -> api.getJson("/v2/filters/" + requireInt(args, "filter_id")));

        add("list_filter_groups", "Lists every filter group.", Schema.object(), true, false,
                args -> api.getJson("/v2/filters/groups"));

        add("get_filter_group", "Returns a filter group with its filters.",
                Schema.object().integer("filter_group_id", "Filter group id", true),
                true, false, args -> api.getJson("/v2/filters/groups/" + requireInt(args, "filter_group_id")));

        add("create_filter", "Creates a script filter, owned by you. filter: " + FILTER_SHAPE + ". Read an existing "
                + "filter with get_filter for the scope and condition values Tank uses. Check it with preview_filters "
                + "before applying it.",
                Schema.object().obj("filter", "The filter, without an id", true),
                false, false, args -> {
                    JsonNode filter = require(args, "filter");
                    if (filter.hasNonNull("id")) {
                        throw new IllegalArgumentException("A new filter has no id; use update_filter to change one");
                    }
                    return api.postJson("/v2/filters", filter);
                });

        add("update_filter", "Replaces a filter's settings, conditions and actions. Send the whole filter as get_filter "
                + "returned it, with your changes; its modified value guards against concurrent edits.",
                Schema.object().integer("filter_id", "Filter id", true)
                        .obj("filter", "The whole filter, including modified", true),
                false, true, args -> api.putJson("/v2/filters/" + requireInt(args, "filter_id"), require(args, "filter")));

        add("create_filter_group", "Creates a filter group, owned by you. group: {name, productName, filterIds}.",
                Schema.object().obj("group", "The group", true),
                false, false, args -> api.postJson("/v2/filters/groups", require(args, "group")));

        add("update_filter_group", "Replaces a filter group's name, product and filters. Send modified from "
                + "get_filter_group.",
                Schema.object().integer("filter_group_id", "Filter group id", true)
                        .obj("group", "{name, productName, filterIds, modified}", true),
                false, true, args -> api.putJson("/v2/filters/groups/" + requireInt(args, "filter_group_id"),
                        require(args, "group")));

        add("apply_filters_to_script", "Applies filters and filter groups to a saved script, in place. The script is "
                + "snapshotted first; the result has the snapshot path and a diff of what changed.",
                Schema.object().integer("script_id", "Script id", true)
                        .integers("filter_ids", "Filters to apply", false)
                        .integers("filter_group_ids", "Filter groups to apply", false),
                false, true, args -> {
                    int id = requireInt(args, "script_id");
                    List<Integer> filterIds = ints(args.get("filter_ids"));
                    List<Integer> groupIds = ints(args.get("filter_group_ids"));
                    if (filterIds.isEmpty() && groupIds.isEmpty()) {
                        throw new IllegalArgumentException("Give filter_ids or filter_group_ids");
                    }
                    JsonNode before = api.getJson("/v2/scripts/" + id + "/steps");
                    Path snapshot = snapshots.save(id, before, "before-filters");
                    ObjectNode body = mapper.createObjectNode();
                    body.put("scriptId", Integer.toString(id));
                    body.set("filterIds", mapper.valueToTree(filterIds));
                    body.set("filterGroupIds", mapper.valueToTree(groupIds));
                    String message = api.postJsonForText("/v2/filters/apply-filters/" + id, body);
                    JsonNode after = api.getJson("/v2/scripts/" + id + "/steps");
                    ObjectNode out = mapper.createObjectNode();
                    out.put("message", message);
                    out.put("snapshot", snapshot.toString());
                    out.set("diff", Steps.diff(before.path("steps"), after.path("steps"), mapper));
                    return out;
                });
    }

    // ---------------------------------------------------------------- helpers

    /** Snapshots the script, saves the new steps, and returns the snapshot path and a diff */
    private ObjectNode save(int scriptId, JsonNode current, JsonNode newSteps, String reason) throws IOException {
        Path snapshot = snapshots.save(scriptId, current, "before-" + reason);
        ObjectNode doc = ((ObjectNode) current).deepCopy();
        doc.set("steps", newSteps);
        doc.remove("permissions");
        JsonNode saved = api.putJson("/v2/scripts/" + scriptId + "/steps", doc);
        ObjectNode out = mapper.createObjectNode();
        out.put("saved", true);
        out.put("snapshot", snapshot.toString());
        out.set("modified", saved.path("modified"));
        out.set("diff", Steps.diff(current.path("steps"), saved.path("steps").isArray() ? saved.path("steps") : newSteps, mapper));
        return out;
    }

    private ObjectNode previewOrSave(int scriptId, JsonNode doc, JsonNode newSteps, boolean save, String reason) throws IOException {
        if (save) {
            return save(scriptId, doc, newSteps, reason);
        }
        ObjectNode out = mapper.createObjectNode();
        out.put("saved", false);
        out.set("diff", Steps.diff(doc.path("steps"), newSteps, mapper));
        return out;
    }

    private JsonNode sections(JsonNode args) {
        JsonNode sections = args.get("sections");
        return sections != null && sections.isArray() && !sections.isEmpty() ? sections
                : mapper.createArrayNode().add("search");
    }

    private static JsonNode require(JsonNode args, String name) {
        JsonNode value = args.get(name);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    private static int requireInt(JsonNode args, String name) {
        JsonNode value = require(args, name);
        if (!value.canConvertToInt() && !(value.isString() && value.asString().matches("-?\\d+"))) {
            throw new IllegalArgumentException(name + " must be an integer");
        }
        return value.asInt();
    }

    private static String requireText(JsonNode args, String name) {
        String value = require(args, name).asString();
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    private static String optText(JsonNode args, String name) {
        JsonNode value = args.get(name);
        return value == null || value.isNull() || value.asString().isBlank() ? null : value.asString();
    }

    private static int optInt(JsonNode args, String name, int fallback) {
        JsonNode value = args.get(name);
        return value == null || value.isNull() ? fallback : value.asInt(fallback);
    }

    private static List<Integer> ints(JsonNode array) {
        List<Integer> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            array.forEach(v -> out.add(v.asInt()));
        }
        return out;
    }
}
