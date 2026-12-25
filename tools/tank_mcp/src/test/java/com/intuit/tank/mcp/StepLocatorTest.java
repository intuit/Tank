package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.intuit.tank.mcp.StepLocator.Layout;
import com.intuit.tank.mcp.StepLocator.Located;
import com.intuit.tank.mcp.TankTools.Result;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public class StepLocatorTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private FakeTank tank;

    @TempDir
    Path home;

    @BeforeEach
    public void start() throws Exception {
        tank = new FakeTank();
        // script 1: a request, a disabled WebSocket step the harness leaves out, a request
        tank.on("GET /v2/scripts/1/steps", 200, json("{'id':1,'name':'Login','modified':'2026-12-01T00:00:00Z','steps':["
                + "{'uuid':'l1','type':'request','label':'open'},"
                + "{'uuid':'ws','type':'websocket','data':[{'key':'ws-enabled','value':'false'}]},"
                + "{'uuid':'l3','type':'request','label':'login'}]}"));
        tank.on("GET /v2/scripts/2/steps", 200, json("{'id':2,'name':'Browse','modified':'2026-12-01T00:00:00Z','steps':["
                + "{'uuid':'b1','type':'request','label':'list'},{'uuid':'b2','type':'request','label':'item'}]}"));
        tank.on("GET /v2/scripts/3/steps", 200, json("{'id':3,'name':'Admin','modified':'2026-12-01T00:00:00Z','steps':["
                + "{'uuid':'a1','type':'request','label':'console'},{'uuid':'a2','type':'request','label':'audit'},"
                + "{'uuid':'a3','type':'request','label':'logout'}]}"));
        // plan Users runs Login then Browse; plan Admins runs Admin
        tank.on("GET /v2/projects/9/full", 200, json("{'id':9,'testPlans':["
                + "{'name':'Users','scriptGroups':[{'name':'g1','scripts':[{'scriptId':1},{'scriptId':2}]}]},"
                + "{'name':'Admins','scriptGroups':[{'name':'g2','scripts':[{'scriptId':3}]}]}]}"));
    }

    @AfterEach
    public void stop() {
        tank.close();
    }

    private String json(String s) {
        return mapper.readTree(s.replace('\'', '"')).toString();
    }

    @Test
    public void aScriptIsNumberedWithoutItsDisabledSteps() {
        Layout layout = new StepLocator(new TankApi(tank.url(), "t", mapper)).layout("r1", "script 1");
        List<Located> steps = layout.plans().get(0);
        assertEquals(2, steps.size());
        assertEquals("l3", steps.get(1).uuid());
        assertEquals(3, steps.get(1).position(), "its place in the script counts the disabled step");
        assertEquals("Login", steps.get(1).scriptName());
    }

    @Test
    public void aProjectIsNumberedPerTestPlanAcrossItsScripts() {
        Layout layout = new StepLocator(new TankApi(tank.url(), "t", mapper)).layout("r2", "project 9");
        assertEquals(List.of("Users", "Admins"), layout.planNames());
        assertEquals(List.of("l1", "l3", "b1", "b2"), layout.plans().get(0).stream().map(Located::uuid).toList());

        // step 3 is b1 in Users and a3 in Admins: the label the run recorded decides
        assertEquals("a3", StepLocator.candidates(layout, 3, "logout").get(0).uuid());
        assertEquals("b1", StepLocator.candidates(layout, 3, "list").get(0).uuid());
        assertEquals(2, StepLocator.candidates(layout, 3, null).size());
        assertEquals("b2", StepLocator.candidates(layout, 4, null).get(0).uuid(), "only Users has a step 4");
        assertTrue(StepLocator.candidates(layout, 9, null).isEmpty());
    }

    @Test
    public void layoutsAreReadOncePerRunAndFilesHaveNone() {
        StepLocator locator = new StepLocator(new TankApi(tank.url(), "t", mapper));
        locator.layout("r3", "project 9");
        locator.layout("r3", "project 9");
        assertEquals(1, tank.requests("GET", "/v2/projects/9/full").size());
        assertNull(locator.layout("r4", "file /tmp/s_H.xml"));
    }

    @Test
    public void aScriptSavedAfterTheRunStartedIsFlagged() {
        Layout layout = new Layout(List.of("p"), List.of(new ArrayList<>()),
                Map.of(1, "2026-12-01T00:00:00Z", 2, "2026-12-03T00:00:00Z", 3, "1796342400000"));
        String warning = StepLocator.staleness(layout, "2026-12-02T00:00:00Z");
        assertTrue(warning.startsWith("Script 2, 3 was saved after"), warning);
        assertNull(StepLocator.staleness(layout, "2026-12-05T00:00:00Z"));
        assertNull(StepLocator.staleness(layout, null));
        assertNull(StepLocator.instant("yesterday"));
    }

    @Test
    public void annotateNamesTheStepOrItsCandidates() {
        Layout layout = new StepLocator(new TankApi(tank.url(), "t", mapper)).layout("r5", "project 9");
        StepLocator locator = new StepLocator(null);
        ObjectNode one = mapper.createObjectNode();
        locator.annotate(one, layout, 2, "login");
        assertEquals("l3", one.get("uuid").asString());
        assertEquals(3, one.get("position").asInt());
        assertEquals("Users", one.get("script").get("testPlan").asString());

        ObjectNode two = mapper.createObjectNode();
        locator.annotate(two, layout, 3, "renamed since");
        assertEquals(2, two.get("candidates").size());
        assertFalse(two.has("uuid"));

        ObjectNode none = mapper.createObjectNode();
        locator.annotate(none, layout, 42, null);
        assertTrue(none.get("location").asString().contains("past the end"));
    }

    /** The whole path: a replay of project 9 fails at step 3 of plan Admins, and get_replay names the step */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void getReplayAndGetReplayStepNameTheFailedStep() throws Exception {
        String report = "{\"summary\":{\"failureCount\":1},\"steps\":[{\"stepIndex\":3,\"info\":\"logout\",\"success\":false,"
                + "\"request\":{\"method\":\"GET\",\"url\":\"https://x/logout\"},\"response\":{\"httpCode\":500},\"errors\":[]}]}";
        String script = "cat > validation-report.json <<'EOF'\n" + report + "\nEOF\nexit 0";
        ReplayManager replays = new ReplayManager(home.resolve("runs"), spec -> {
            List<String> command = new ArrayList<>(List.of("/bin/sh", "-c", script, "debugger"));
            command.addAll(spec.debuggerArgs("http://tank"));
            return command;
        }, Map.of(), 2, mapper);
        try {
            TankTools tools = new TankTools(new TankApi(tank.url(), "t", mapper), new SnapshotStore(home.resolve("s"), mapper),
                    home, mapper, replays);
            Result run = tools.call("replay", mapper.readTree("{\"project_id\":9}"));
            JsonNode failed = run.json().get("failedSteps").get(0);
            assertEquals("a3", failed.get("uuid").asString(), run.json().toString());
            assertEquals(3, failed.get("script").get("id").asInt());
            assertEquals("Admins", failed.get("script").get("testPlan").asString());
            assertFalse(run.json().has("locationWarning"), "the scripts were saved before the run");

            String runId = run.json().get("runId").asString();
            JsonNode step = tools.call("get_replay_step", mapper.readTree("{\"run_id\":\"" + runId + "\",\"step\":3}")).json();
            assertEquals("a3", step.get("uuid").asString());
            assertEquals("project 9", step.get("source").asString());

            tank.on("GET /v2/projects/9/full", 500, "down");
            JsonNode again = tools.call("get_replay", mapper.readTree("{\"run_id\":\"" + runId + "\"}")).json();
            assertEquals("a3", again.get("failedSteps").get(0).get("uuid").asString(), "the layout is cached per run");
        } finally {
            replays.shutdown();
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void aLookupErrorNeverHidesTheResult() throws Exception {
        String report = "{\"summary\":{\"failureCount\":1},\"steps\":[{\"stepIndex\":1,\"success\":false,\"errors\":[]}]}";
        String script = "cat > validation-report.json <<'EOF'\n" + report + "\nEOF\nexit 0";
        ReplayManager replays = new ReplayManager(home.resolve("runs"), spec -> List.of("/bin/sh", "-c", script), Map.of(), 2, mapper);
        try {
            TankTools tools = new TankTools(new TankApi(tank.url(), "t", mapper), new SnapshotStore(home.resolve("s"), mapper),
                    home, mapper, replays);
            Result run = tools.call("replay", mapper.readTree("{\"script_id\":404}"));
            assertFalse(run.isError());
            assertEquals("FAIL", run.json().get("verdict").asString());
            assertTrue(run.json().get("locationError").asString().startsWith("Could not map steps"), run.json().toString());
        } finally {
            replays.shutdown();
        }
    }
}
