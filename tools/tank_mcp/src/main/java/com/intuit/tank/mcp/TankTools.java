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
import java.util.Optional;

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
    private final ReplayManager replays;
    private final StepLocator locator;

    public TankTools(TankApi api, SnapshotStore snapshots, Path downloads, JsonMapper mapper) {
        this(api, snapshots, downloads, mapper, null);
    }

    /** @param replays runs the headless debugger; null leaves the replay tools out */
    public TankTools(TankApi api, SnapshotStore snapshots, Path downloads, JsonMapper mapper, ReplayManager replays) {
        this.api = api;
        this.snapshots = snapshots;
        this.downloads = downloads;
        this.mapper = mapper;
        this.replays = replays;
        this.locator = new StepLocator(api);
        registerDiscovery();
        registerScripts();
        registerStepOperations();
        registerFilters();
        registerAnalysis();
        if (replays != null) {
            registerReplays();
        }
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
        add("list_projects", "Lists Tank projects, most recently modified first, as {items, total, page, size}. query matches text in "
                + "the name, product or comments; filter the results for an exact name yourself.",
                Schema.object().string("query", "Text the name, product or comments contain", false)
                        .integer("page", "Zero-based page (default 0)", false)
                        .integer("size", "Page size, 1 to 200 (default 50)", false),
                true, false, args -> api.getJson(TankApi.path("/v2/projects", paged(args))));

        add("get_project", "Returns a project with its variables, test plans and script groups.",
                Schema.object().integer("project_id", "Project id", true),
                true, false, args -> api.getJson("/v2/projects/" + requireInt(args, "project_id")));

        add("list_scripts", "Lists Tank scripts, most recently modified first, as {items, total, page, size}. query matches text in "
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

    // ---------------------------------------------------------------- analysis

    private final ScriptAnalyzer analyzer = new ScriptAnalyzer(JsonMapper.builder().build());

    private List<ScriptAnalyzer.Exchange> exchanges(JsonNode args, int[] responsesRead) throws IOException {
        boolean script = args.hasNonNull("script_id");
        boolean har = optText(args, "har_file") != null;
        if (script == har) {
            throw new IllegalArgumentException("Give exactly one of script_id and har_file");
        }
        if (har) {
            Path file = Path.of(optText(args, "har_file"));
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("No such file: " + file);
            }
            return analyzer.fromHar(mapper.readTree(Files.readString(file)));
        }
        int id = requireInt(args, "script_id");
        JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
        return analyzer.fromScript(doc.path("steps"), uuid -> recordedResponse(id, uuid),
                optInt(args, "max_responses", 300), responsesRead);
    }

    /** A step's recorded response body, or null when there is none */
    private String recordedResponse(int scriptId, String uuid) {
        try {
            return api.getText("/v2/scripts/" + scriptId + "/steps/" + uuid + "/response");
        } catch (TankApiException e) {
            if (e.status() == 404) {
                return null;
            }
            throw e;
        }
    }

    private void registerAnalysis() {
        add("analyze_script", "Analyzes a saved script (script_id) or a HAR file before import (har_file) for what a "
                + "load test needs: hosts (first-party, third-party service, other, or already parameterized), static "
                + "assets, browser and tracing headers to strip, credentials in the recording (keys only), and "
                + "correlations: values a response handed out (JSON body, header, cookie, hidden HTML input, redirect) "
                + "that later requests send back literally. Each correlation has the variable to create, the source "
                + "step and lookup, the steps that use it, and the assignment to add. Reads recorded responses from "
                + "Tank, so a large script takes a while.",
                Schema.object().integer("script_id", "A saved script", false)
                        .string("har_file", "Absolute path of a .har file", false)
                        .integer("max_responses", "Read at most this many recorded responses (default 300)", false),
                true, false, args -> {
                    int[] read = { 0 };
                    List<ScriptAnalyzer.Exchange> exchanges = exchanges(args, read);
                    ObjectNode out = analyzer.analyze(exchanges, args.hasNonNull("script_id"));
                    if (args.hasNonNull("script_id")) {
                        out.put("responsesRead", read[0]);
                    }
                    return out;
                });

        add("suggest_filters", "Drafts reusable filters for a script or HAR: one per first-party host to replace it "
                + "with a #{variable} (which passes the debugger's hostname check), one to remove third-party services, "
                + "one to remove static assets, one to strip browser and tracing headers. Returns the filter JSON for "
                + "create_filter and the project variables to set. Creates nothing.",
                Schema.object().integer("script_id", "A saved script", false)
                        .string("har_file", "Absolute path of a .har file", false)
                        .string("product_name", "Product to set on the filters", false),
                true, false, args -> {
                    ObjectNode body = mapper.createObjectNode();
                    body.setAll((ObjectNode) args);
                    body.put("max_responses", 0); // filters don't need the responses
                    return analyzer.suggestFilters(exchanges(body, new int[] { 0 }), optText(args, "product_name"));
                });

        add("prepare_har", "Cleans a HAR saved from a browser before import_recording, writing a new file and never "
                + "changing the original. Tank's import keeps every header, cookie and body it is given, so this "
                + "removes, by default: requests to third-party services (analytics, ads, monitoring), static assets "
                + "(scripts, styles, images, fonts), the recorded request cookies (a replay's cookie jar gets fresh "
                + "ones), and credential values (password, secret, api key and similar fields in query strings, form "
                + "and JSON bodies and headers), which become #{variables} to set in the project. Authorization "
                + "headers are kept unless redact_authorization. Reports counts, hosts and variable names, never values.",
                Schema.object().string("har_file", "Absolute path of the .har file", true)
                        .string("out_file", "Where to write the result (default: <name>.prepared.har beside it)", false)
                        .bool("remove_third_party", "Remove third-party services (default true)")
                        .bool("remove_static", "Remove static assets (default true)")
                        .strings("remove_hosts", "Also remove these hosts and their subdomains", false)
                        .bool("strip_cookies", "Remove recorded request cookies (default true)")
                        .bool("redact_credentials", "Replace credential values with #{variables} (default true)")
                        .bool("redact_authorization", "Replace Authorization header values with #{authorization} (default false)")
                        .bool("dry_run", "Only report what would change (default false)"),
                false, false, args -> {
                    Path in = Path.of(requireText(args, "har_file"));
                    if (!Files.isRegularFile(in)) {
                        throw new IllegalArgumentException("No such file: " + in);
                    }
                    String name = in.getFileName().toString().replaceFirst("(?i)\\.har$", "");
                    Path out = optText(args, "out_file") != null ? Path.of(optText(args, "out_file"))
                            : in.resolveSibling(name + ".prepared.har");
                    if (out.toAbsolutePath().normalize().equals(in.toAbsolutePath().normalize())) {
                        throw new IllegalArgumentException("out_file is the original HAR: give another path");
                    }
                    List<String> hosts = new ArrayList<>();
                    args.path("remove_hosts").forEach(h -> hosts.add(h.asString()));
                    HarPreparer.Options options = new HarPreparer.Options(
                            args.path("remove_third_party").asBoolean(true), args.path("remove_static").asBoolean(true),
                            hosts, args.path("strip_cookies").asBoolean(true), args.path("redact_credentials").asBoolean(true),
                            args.path("redact_authorization").asBoolean(false));
                    HarPreparer.Prepared prepared = new HarPreparer(mapper).prepare(mapper.readTree(Files.readString(in)), options);
                    ObjectNode report = prepared.report();
                    if (args.path("dry_run").asBoolean(false)) {
                        report.put("written", false);
                    } else {
                        Files.writeString(out, mapper.writeValueAsString(prepared.har()));
                        report.put("written", true);
                        report.put("output", out.toAbsolutePath().toString());
                    }
                    return report;
                });

        add("apply_correlation", "Makes a value a response hands out into a variable: adds an assignment to the source "
                + "step (variable = the lookup, read after the response) and replaces the literal value, raw or "
                + "URL-encoded, with #{variable} in every later step's URL, path, query strings, post data, headers, "
                + "cookies and body. Take source_uuid, location, lookup and variable from an analyze_script correlation. "
                + "Snapshots the script first. With dry_run it only returns the diff.",
                Schema.object().integer("script_id", "Script id", true)
                        .string("source_uuid", "uuid of the step whose response has the value", true)
                        .enumeration("location", "Where the value is in that response", List.of("body", "header", "cookie"))
                        .string("lookup", "For body, a path such as /data/token (arrays from 1); for header or cookie, its name", true)
                        .string("variable", "Variable name: letters, digits and underscores", true)
                        .string("value", "The literal value to replace; read from the recorded response when left out", false)
                        .bool("dry_run", "Only return the diff (default false)"),
                false, true, args -> {
                    int id = requireInt(args, "script_id");
                    String sourceUuid = requireText(args, "source_uuid");
                    String location = Optional.ofNullable(optText(args, "location")).orElse("body");
                    String lookup = requireText(args, "lookup");
                    String variable = requireText(args, "variable");
                    if (!variable.matches("[A-Za-z][A-Za-z0-9_]*")) {
                        throw new IllegalArgumentException("variable must be letters, digits and underscores, starting with a letter");
                    }
                    JsonNode doc = api.getJson("/v2/scripts/" + id + "/steps");
                    JsonNode steps = doc.path("steps");
                    int sourceIndex = -1;
                    for (int i = 0; i < steps.size(); i++) {
                        if (sourceUuid.equals(Steps.text(steps.get(i), "uuid"))) {
                            sourceIndex = i;
                        }
                    }
                    if (sourceIndex < 0) {
                        throw new IllegalArgumentException("No step with uuid " + sourceUuid);
                    }
                    String value = optText(args, "value");
                    if (value == null) {
                        value = recordedValue(id, steps.get(sourceIndex), location, lookup);
                    }
                    ArrayNode edited = (ArrayNode) steps.deepCopy();
                    addAssignment((ObjectNode) edited.get(sourceIndex), variable, location, lookup);
                    int replaced = 0;
                    for (int i = sourceIndex + 1; i < edited.size(); i++) {
                        replaced += replaceLiteral((ObjectNode) edited.get(i), value, "#{" + variable + "}", !"cookie".equals(location));
                    }
                    if (replaced == 0) {
                        throw new IllegalArgumentException("No later step sends the value " + ScriptAnalyzer.preview(value)
                                + " literally; nothing to correlate");
                    }
                    ObjectNode out = previewOrSave(id, doc, edited, !args.path("dry_run").asBoolean(false), "correlate-" + variable);
                    out.put("variable", variable);
                    out.put("value", ScriptAnalyzer.preview(value));
                    out.put("replacements", replaced);
                    return out;
                });
    }

    /** Reads the value a lookup gives in a step's recorded response */
    private String recordedValue(int scriptId, JsonNode step, String location, String lookup) {
        String value = null;
        if ("body".equals(location)) {
            String body = recordedResponse(scriptId, Steps.text(step, "uuid"));
            if (body == null) {
                throw new IllegalArgumentException("The source step has no recorded response; pass value");
            }
            try {
                value = ScriptAnalyzer.evaluateJsonLookup(mapper.readTree(body.strip()), lookup);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("The source step's recorded response is not JSON; pass value");
            }
        } else {
            String field = "header".equals(location) ? "responseheaders" : "responseCookies";
            for (JsonNode kv : step.path(field)) {
                if (lookup.equalsIgnoreCase(String.valueOf(Steps.text(kv, "key")))) {
                    value = Steps.text(kv, "value");
                }
            }
        }
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("The lookup " + lookup + " finds nothing in the source step's recorded " + location);
        }
        return value;
    }

    private void addAssignment(ObjectNode step, String variable, String location, String lookup) {
        ArrayNode data = step.path("responseData").isArray() ? (ArrayNode) step.get("responseData") : step.putArray("responseData");
        ObjectNode assignment = null;
        for (JsonNode d : data) {
            if (variable.equals(Steps.text(d, "key")) && String.valueOf(Steps.text(d, "type")).endsWith("Assignment")) {
                assignment = (ObjectNode) d;
            }
        }
        if (assignment == null) {
            assignment = data.addObject();
        }
        assignment.put("key", variable);
        assignment.put("value", "=" + lookup);
        assignment.put("type", switch (location) {
            case "header" -> "headerAssignment";
            case "cookie" -> "cookieAssignment";
            default -> "bodyAssignment";
        });
        assignment.put("phase", "POST_REQUEST");
    }

    /** Replaces the value in a request's fields and key/value lists; returns how many fields changed */
    private static int replaceLiteral(ObjectNode step, String value, String replacement, boolean cookies) {
        int count = 0;
        for (String field : List.of("url", "simplePath", "label", "payload")) {
            count += replaceIn(step, field, value, replacement);
        }
        List<String> lists = new ArrayList<>(List.of("queryStrings", "postDatas", "requestheaders"));
        if (cookies) {
            lists.add("requestCookies");
        }
        for (String list : lists) {
            for (JsonNode item : step.path(list)) {
                // the agent's cookie jar sends cookies, also the ones a recorded Cookie header carried
                boolean cookieHeader = "requestheaders".equals(list) && "cookie".equalsIgnoreCase(String.valueOf(Steps.text(item, "key")));
                if (item instanceof ObjectNode o && (cookies || !cookieHeader)) {
                    count += replaceIn(o, "value", value, replacement);
                }
            }
        }
        return count;
    }

    private static int replaceIn(ObjectNode node, String field, String value, String replacement) {
        JsonNode current = node.get(field);
        if (current == null || !current.isString()) {
            return 0;
        }
        String text = current.asString();
        String changed = text;
        for (String form : ScriptAnalyzer.forms(value)) {
            changed = changed.replace(form, replacement);
        }
        if (changed.equals(text)) {
            return 0;
        }
        node.put(field, changed);
        return 1;
    }

    // ---------------------------------------------------------------- replays

    private void registerReplays() {
        add("replay", "Replays a script with the headless debugger on this machine, one virtual user, think times "
                + "skipped, and reports the result: verdict (PASS, PASS WITH WARNINGS, FAIL, ERROR), the summary counts, "
                + "and each failed step (n, url, httpCode, validation errors, variables it changed). It sends REAL "
                + "requests to the hosts in the script. Give exactly one of project_id (the project's script and "
                + "variables), script_id (a saved script; give the variables it needs) or script_file (harness XML "
                + "from download_script). With wait=false it returns a run_id at once; read it with get_replay. Up to 8 "
                + "replays run at once; the rest queue.",
                Schema.object().integer("project_id", "Replay this project", false)
                        .integer("script_id", "Replay this saved script, without a project", false)
                        .string("script_file", "Replay this harness XML file", false)
                        .obj("variables", "{name: value} variables to add or set over the project's", false)
                        .integer("stop_at_step", "Run steps 1 to n only", false)
                        .bool("allow_unfiltered", "Replay even if the script fails the hostname replacement check")
                        .integer("timeout_seconds", "Stop the run after this long (default 900)", false)
                        .bool("wait", "Wait for the run to finish (default true)"),
                false, false, args -> {
                    Map<String, String> variables = new LinkedHashMap<>();
                    JsonNode vars = args.get("variables");
                    if (vars != null && vars.isObject()) {
                        vars.properties().forEach(e -> variables.put(e.getKey(), e.getValue().asString()));
                    }
                    ReplayManager.ReplaySpec spec = new ReplayManager.ReplaySpec(
                            args.hasNonNull("project_id") ? requireInt(args, "project_id") : null,
                            args.hasNonNull("script_id") ? requireInt(args, "script_id") : null,
                            optText(args, "script_file") == null ? null : Path.of(optText(args, "script_file")),
                            variables,
                            args.hasNonNull("stop_at_step") ? requireInt(args, "stop_at_step") : null,
                            args.path("allow_unfiltered").asBoolean(false),
                            optInt(args, "timeout_seconds", 900));
                    String id = replays.start(spec);
                    boolean wait = args.path("wait").asBoolean(true);
                    return locate(replays.status(id, wait ? spec.timeoutSeconds() + 30 : 0, 20));
                });

        add("get_replay", "Reports a replay's state, and once it has finished, its verdict, summary and failed steps. "
                + "Each failed step names the script it ran from (script {id, name}), its uuid and its position in "
                + "that script, ready for edit_script_steps; n is the run's own step number. wait_seconds waits for "
                + "it to finish first.",
                Schema.object().string("run_id", "The run_id replay returned", true)
                        .integer("wait_seconds", "Wait up to this long for the run to finish (default 0)", false)
                        .integer("max_failed_steps", "Report at most this many failed steps (default 20)", false),
                true, false, args -> locate(replays.status(requireText(args, "run_id"), optInt(args, "wait_seconds", 0),
                        optInt(args, "max_failed_steps", 20))));

        add("get_replay_step", "Returns everything a replay recorded for one step: the request and response with "
                + "headers and bodies, the variables it changed, and validation errors, with the script, uuid and "
                + "position it ran from. Use it to diagnose a failed step.",
                Schema.object().string("run_id", "The run", true)
                        .integer("step", "Step number n, as get_replay reports it", true)
                        .integer("max_chars", "Truncate each body to this many characters (default 4000)", false),
                true, false, args -> locate(replays.step(requireText(args, "run_id"), requireInt(args, "step"),
                        optInt(args, "max_chars", 4000))));

        add("list_replays", "Lists recent replays, newest first, with their state and counts.",
                Schema.object().integer("limit", "How many (default 20)", false),
                true, false, args -> replays.list(optInt(args, "limit", 20)));

        add("get_replay_files", "Returns the paths of a replay's files (output.log, validation-report.json, "
                + "debugger.log, console.log), for the user to open.",
                Schema.object().string("run_id", "The run", true),
                true, false, args -> replays.artifacts(requireText(args, "run_id")));

        add("cancel_replay", "Stops a queued or running replay.",
                Schema.object().string("run_id", "The run", true),
                false, false, args -> mapper.getNodeFactory().booleanNode(replays.cancel(requireText(args, "run_id"))));
    }

    /**
     * Adds to each failed step (get_replay) or to the step (get_replay_step) the script, uuid and position it ran
     * from, so a fix can name the step. Never fails the call: a lookup error is reported beside the result.
     */
    private ObjectNode locate(ObjectNode result) {
        boolean oneStep = result.has("results");
        JsonNode failed = result.path("failedSteps");
        if (!oneStep && (!failed.isArray() || failed.isEmpty())) {
            return result;
        }
        try {
            StepLocator.Layout layout = locator.layout(result.path("runId").asString(), Steps.text(result, "source"));
            if (layout == null) {
                return result; // a harness XML file: its steps have no uuids
            }
            if (oneStep) {
                JsonNode first = result.path("results").path(0);
                locator.annotate(result, layout, result.path("n").asInt(), Steps.text(first, "info"));
            } else {
                for (JsonNode step : failed) {
                    locator.annotate((ObjectNode) step, layout, step.path("n").asInt(), Steps.text(step, "info"));
                }
            }
            String stale = StepLocator.staleness(layout, Steps.text(result, "started"));
            if (stale != null) {
                result.put("locationWarning", stale);
            }
        } catch (RuntimeException e) {
            result.put("locationError", "Could not map steps to the script: " + e.getMessage());
        }
        return result;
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
