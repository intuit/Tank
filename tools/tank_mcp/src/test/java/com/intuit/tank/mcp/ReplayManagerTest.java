package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.intuit.tank.mcp.ReplayManager.ReplaySpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs a shell script in place of the debugger: it writes the files the debugger writes and exits as told */
@DisabledOnOs(OS.WINDOWS)
public class ReplayManagerTest {

    private static final String PASS_REPORT = "{\"summary\":{\"totalSteps\":2,\"executedCount\":2,\"successCount\":2,"
            + "\"failureCount\":0,\"skippedCount\":0},\"steps\":[{\"stepIndex\":1,\"success\":true},{\"stepIndex\":2,\"success\":true}]}";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private ReplayManager manager;

    @TempDir
    Path home;

    @AfterEach
    public void stop() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    /** A manager whose "debugger" runs this shell script, with the debugger's arguments as $@ */
    private ReplayManager manager(String script, int maxParallel) {
        manager = new ReplayManager(home.resolve("runs"), spec -> {
            List<String> command = new ArrayList<>(List.of("/bin/sh", "-c", script, "debugger"));
            command.addAll(spec.debuggerArgs("http://tank"));
            return command;
        }, Map.of("TANK_TOKEN", "tok-from-env"), maxParallel, mapper);
        return manager;
    }

    private static String writes(String report, int exit) {
        return "cat > validation-report.json <<'EOF'\n" + report + "\nEOF\necho 'step results' > output.log\n"
                + "echo '2026-12-24  18:45:28,123 PST  WARN BaseCommonsXmlConfig:133 - Child configuration with key products "
                + "has no entry in config file.' > debugger.log\nexit " + exit;
    }

    private static ReplaySpec project(int id) {
        return new ReplaySpec(id, null, null, null, null, false, 60);
    }

    @Test
    public void aCleanRunPasses() throws Exception {
        ReplayManager m = manager(writes(PASS_REPORT, 0), 8);
        JsonNode status = m.status(m.start(project(5)), 30, 20);

        assertEquals("finished", status.get("state").asString());
        assertEquals(0, status.get("exitCode").asInt());
        assertEquals("PASS", status.get("verdict").asString(), status.toString());
        assertFalse(status.has("debuggerLogWarnings"), "config noise is not a warning");
        assertEquals(2, status.get("summary").get("successCount").asInt());
        assertEquals("project 5", status.get("source").asString());
        assertTrue(Files.exists(Path.of(status.get("dir").asString()).resolve("output.log")));
    }

    @Test
    public void failuresAreGroupedByStepWithTheirCause() throws Exception {
        String failed = "{\"stepIndex\":3,\"info\":\"login\",\"success\":false,"
                + "\"request\":{\"method\":\"POST\",\"url\":\"https://x/login\",\"body\":\"" + "b".repeat(5000) + "\"},"
                + "\"response\":{\"httpCode\":401,\"httpMessage\":\"Unauthorized\",\"body\":\"denied\"},"
                + "\"variableChanges\":{\"csrf\":{\"before\":null,\"after\":\"x\"}},"
                + "\"errors\":[{\"message\":\"status 401\",\"rawValidation\":\"httpCode == 200\"}]}";
        String report = "{\"summary\":{\"totalSteps\":4,\"successCount\":1,\"failureCount\":2},\"steps\":["
                + "{\"stepIndex\":1,\"success\":true}," + failed + "," + failed + ",{\"stepIndex\":2,\"skipped\":true}]}";
        ReplayManager m = manager(writes(report, 0), 8);
        String id = m.start(project(5));
        JsonNode status = m.status(id, 30, 20);

        assertEquals("FAIL", status.get("verdict").asString());
        JsonNode step = status.get("failedSteps").get(0);
        assertEquals(1, status.get("failedSteps").size());
        assertEquals(3, step.get("n").asInt());
        assertEquals(2, step.get("occurrences").asInt());
        assertEquals(401, step.get("httpCode").asInt());
        assertEquals("https://x/login", step.get("url").asString());
        assertEquals("status 401", step.get("errors").get(0).get("message").asString());
        assertEquals("csrf", step.get("variablesChanged").get(0).asString());
        assertFalse(status.has("countMismatch"));

        JsonNode detail = m.step(id, 3, 100);
        assertEquals(2, detail.get("resultCount").asInt());
        assertTrue(detail.get("results").get(0).get("request").get("body").asString().length() < 200);
        assertEquals("denied", detail.get("results").get(0).get("response").get("body").asString());
        assertTrue(m.step(id, 9, 100).has("note"));
    }

    @Test
    public void disagreeingCountsAreReported() throws Exception {
        String report = "{\"summary\":{\"failureCount\":3},\"steps\":[{\"stepIndex\":1,\"success\":false}]}";
        ReplayManager m = manager(writes(report, 0), 8);
        JsonNode status = m.status(m.start(project(1)), 30, 20);
        assertTrue(status.get("countMismatch").asString().contains("3"), status.toString());
    }

    @Test
    public void realLogWarningsMakeAPassWithWarnings() throws Exception {
        ReplayManager m = manager(writes(PASS_REPORT, 0).replace("exit 0",
                "echo '2026-12-24  18:45:28,123 PST  WARN JsonResponse:88 - Cannot parse body' >> debugger.log\nexit 0"), 8);
        JsonNode status = m.status(m.start(project(1)), 30, 20);
        assertEquals("PASS WITH WARNINGS", status.get("verdict").asString());
        assertEquals(1, status.get("debuggerLogWarnings").size());
        assertTrue(status.get("debuggerLogWarnings").get(0).asString().contains("Cannot parse body"));
    }

    @Test
    public void anUnfilteredScriptIsAFailWithTheWayOut() throws Exception {
        ReplayManager m = manager("exit 1", 8);
        JsonNode status = m.status(m.start(project(1)), 30, 20);
        assertTrue(status.get("verdict").asString().startsWith("FAIL"));
        assertTrue(status.get("verdict").asString().contains("allow_unfiltered"));
    }

    @Test
    public void aDebuggerErrorShowsTheConsole() throws Exception {
        ReplayManager m = manager("echo 'Cannot reach Tank'; exit 3", 8);
        JsonNode status = m.status(m.start(project(1)), 30, 20);
        assertTrue(status.get("verdict").asString().startsWith("ERROR"));
        assertTrue(status.get("consoleTail").asString().contains("Cannot reach Tank"));
    }

    @Test
    public void argumentsCarryTheSpecAndTheTokenStaysInTheEnvironment() throws Exception {
        ReplayManager m = manager("printf '%s\\n' \"$@\" > args.txt; printf '%s' \"$TANK_TOKEN\" > token.txt", 8);
        Path file = Files.writeString(home.resolve("s_H.xml"), "<x/>");
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("host", "https://qa");
        vars.put("user", "a b");
        String id = m.start(new ReplaySpec(null, null, file, vars, 4, true, 60));
        JsonNode status = m.status(id, 30, 20);

        Path dir = Path.of(status.get("dir").asString());
        List<String> args = Files.readAllLines(dir.resolve("args.txt"));
        assertEquals(List.of("--headless", "-h=http://tank", "--script-file=" + file.toAbsolutePath(), "--var",
                "host=https://qa", "--var", "user=a b", "--stop-at-step=4", "--allow-unfiltered"), args);
        assertEquals("tok-from-env", Files.readString(dir.resolve("token.txt")));
        assertFalse(String.join(" ", args).contains("tok-from-env"));
    }

    @Test
    public void aRunPastItsTimeoutIsStopped() throws Exception {
        ReplayManager m = manager("sleep 30", 8);
        JsonNode status = m.status(m.start(new ReplaySpec(1, null, null, null, null, false, 1)), 30, 20);
        assertEquals(ReplayManager.EXIT_TIMEOUT, status.get("exitCode").asInt());
        assertTrue(status.get("verdict").asString().contains("timeout"));
    }

    @Test
    public void runsBeyondTheLimitQueueAndCanBeCancelled() throws Exception {
        ReplayManager m = manager("sleep 30", 1);
        String first = m.start(project(1));
        String second = m.start(project(2));
        Thread.sleep(500);

        assertEquals("running", m.status(first, 0, 20).get("state").asString());
        assertEquals("queued", m.status(second, 0, 20).get("state").asString());

        assertTrue(m.cancel(first));
        assertEquals(ReplayManager.EXIT_CANCELLED, m.status(first, 30, 20).get("exitCode").asInt());
        // the queued run now gets the slot
        Thread.sleep(500);
        assertEquals("running", m.status(second, 0, 20).get("state").asString());
        assertTrue(m.cancel(second));
        m.status(second, 30, 20);
    }

    @Test
    public void listShowsRunsNewestFirstWithCounts() throws Exception {
        ReplayManager m = manager(writes(PASS_REPORT, 0), 8);
        String a = m.start(project(1));
        m.status(a, 30, 20);
        Thread.sleep(1100); // run ids start with a timestamp to the second
        String b = m.start(project(2));
        m.status(b, 30, 20);

        JsonNode list = m.list(10);
        assertEquals(b, list.get(0).get("runId").asString());
        assertEquals(2, list.get(0).get("successCount").asInt());
        assertTrue(m.artifacts(a).has("validation-report.json"));
    }

    @Test
    public void badSpecsAndRunIdsAreRefused() {
        ReplayManager m = manager("exit 0", 8);
        assertThrows(IllegalArgumentException.class, () -> new ReplaySpec(1, 2, null, null, null, false, 60));
        assertThrows(IllegalArgumentException.class, () -> new ReplaySpec(null, null, null, null, null, false, 60));
        assertThrows(IllegalArgumentException.class, () -> new ReplaySpec(1, null, null, null, 0, false, 60));
        assertThrows(IllegalArgumentException.class, () -> m.status("../etc", 0, 20));
        assertThrows(IllegalArgumentException.class, () -> m.start(new ReplaySpec(null, null, home.resolve("none.xml"), null, null, false, 60)));
    }

    @Test
    public void aLauncherFailureIsReported() throws Exception {
        manager = new ReplayManager(home.resolve("runs"), spec -> {
            throw new java.io.IOException("GET /v2/tools/debugger returned 404");
        }, Map.of(), 8, mapper);
        JsonNode status = manager.status(manager.start(project(1)), 30, 20);
        assertEquals(ReplayManager.EXIT_LAUNCH_FAILED, status.get("exitCode").asInt());
        assertTrue(status.get("consoleTail").asString().contains("404"));
    }
}
