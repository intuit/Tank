package com.intuit.tank.mcp;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a replay's step number back to the script step it ran. The harness numbers the steps of each test plan from 1,
 * across its script groups and scripts in order, and leaves out disabled WebSocket steps (ConverterUtil); it records
 * neither the script nor the step uuid, so this rebuilds that numbering from the scripts as they are now.
 */
final class StepLocator {

    /** One step of the replayed workload */
    record Located(String plan, int scriptId, String scriptName, int position, String uuid, String label) {
    }

    /** Each test plan's steps in run order, and the scripts read, with when each was last saved */
    record Layout(List<String> planNames, List<List<Located>> plans, Map<Integer, String> modified) {
    }

    private final TankApi api;
    private final Map<String, Layout> cache = new ConcurrentHashMap<>();

    StepLocator(TankApi api) {
        this.api = api;
    }

    /** The layout of what a run replayed, from its source ("project 12" or "script 7"); null for a file */
    Layout layout(String runId, String source) {
        if (source == null) {
            return null;
        }
        Layout cached = cache.get(runId);
        if (cached != null) {
            return cached;
        }
        Layout layout;
        Map<Integer, JsonNode> scripts = new HashMap<>();
        if (source.startsWith("script ")) {
            int id = Integer.parseInt(source.substring("script ".length()).trim());
            List<Located> steps = new ArrayList<>();
            add(steps, null, id, scripts);
            layout = new Layout(List.of("script"), List.of(steps), modified(scripts));
        } else if (source.startsWith("project ")) {
            int id = Integer.parseInt(source.substring("project ".length()).trim());
            JsonNode project = api.getJson("/v2/projects/" + id + "/full");
            List<String> names = new ArrayList<>();
            List<List<Located>> plans = new ArrayList<>();
            for (JsonNode plan : project.path("testPlans")) {
                String planName = Steps.text(plan, "name");
                List<Located> steps = new ArrayList<>();
                for (JsonNode group : plan.path("scriptGroups")) {
                    for (JsonNode script : group.path("scripts")) {
                        add(steps, planName, script.path("scriptId").asInt(), scripts);
                    }
                }
                names.add(planName);
                plans.add(steps);
            }
            layout = new Layout(names, plans, modified(scripts));
        } else {
            return null; // a harness XML file has no uuids to map to
        }
        cache.put(runId, layout);
        return layout;
    }

    private void add(List<Located> steps, String plan, int scriptId, Map<Integer, JsonNode> scripts) {
        JsonNode doc = scripts.computeIfAbsent(scriptId, id -> api.getJson("/v2/scripts/" + id + "/steps"));
        String name = Steps.text(doc, "name");
        int position = 0;
        for (JsonNode step : doc.path("steps")) {
            position++;
            if (isDisabledWebSocketStep(step)) {
                continue; // kept in the script, left out of the test
            }
            steps.add(new Located(plan, scriptId, name, position, Steps.text(step, "uuid"), Steps.text(step, "label")));
        }
    }

    private static Map<Integer, String> modified(Map<Integer, JsonNode> scripts) {
        Map<Integer, String> out = new HashMap<>();
        scripts.forEach((id, doc) -> out.put(id, Steps.text(doc, "modified")));
        return out;
    }

    static boolean isDisabledWebSocketStep(JsonNode step) {
        if (!"websocket".equals(Steps.text(step, "type"))) {
            return false;
        }
        for (JsonNode data : step.path("data")) {
            if ("ws-enabled".equals(Steps.text(data, "key")) && "false".equalsIgnoreCase(Steps.text(data, "value"))) {
                return true;
            }
        }
        return false;
    }

    /** The steps step n could be: one per test plan long enough, narrowed by the label the run recorded */
    static List<Located> candidates(Layout layout, int n, String label) {
        List<Located> all = new ArrayList<>();
        for (List<Located> plan : layout.plans()) {
            if (n >= 1 && n <= plan.size()) {
                all.add(plan.get(n - 1));
            }
        }
        if (all.size() > 1 && label != null) {
            List<Located> byLabel = all.stream().filter(l -> Objects.equals(l.label(), label)).toList();
            if (!byLabel.isEmpty()) {
                return byLabel;
            }
        }
        return all;
    }

    /** Adds script, uuid and position (or candidates) to a failed-step or step result that has n */
    void annotate(ObjectNode target, Layout layout, int n, String label) {
        List<Located> found = candidates(layout, n, label);
        if (found.size() == 1) {
            put(target, found.get(0), layout.plans().size() > 1);
        } else if (found.isEmpty()) {
            target.put("location", "step " + n + " is past the end of every test plan's scripts: they changed since the run");
        } else {
            ArrayNode list = target.putArray("candidates");
            found.stream().limit(5).forEach(l -> put(list.addObject(), l, true));
        }
    }

    private static void put(ObjectNode target, Located l, boolean withPlan) {
        ObjectNode script = target.putObject("script");
        script.put("id", l.scriptId());
        script.put("name", l.scriptName());
        if (withPlan && l.plan() != null) {
            script.put("testPlan", l.plan());
        }
        target.put("uuid", l.uuid());
        target.put("position", l.position());
    }

    /** ISO-8601 text or epoch milliseconds; null for anything else */
    static Instant instant(String value) {
        if (value == null) {
            return null;
        }
        if (value.matches("\\d{10,}")) {
            return Instant.ofEpochMilli(Long.parseLong(value));
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null; // an unexpected format: no warning rather than a wrong one
        }
    }

    /** A warning when a script was saved after the run started, since positions may then be off */
    static String staleness(Layout layout, String runStarted) {
        if (runStarted == null) {
            return null;
        }
        try {
            Instant started = Instant.parse(runStarted);
            List<String> changed = new ArrayList<>();
            layout.modified().forEach((id, modified) -> {
                Instant saved = instant(modified);
                if (saved != null && saved.isAfter(started)) {
                    changed.add(String.valueOf(id));
                }
            });
            return changed.isEmpty() ? null
                    : "Script " + String.join(", ", changed.stream().sorted().toList()) + " was saved after this run "
                            + "started: uuid and position are where those steps are now, which may not be what ran";
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
