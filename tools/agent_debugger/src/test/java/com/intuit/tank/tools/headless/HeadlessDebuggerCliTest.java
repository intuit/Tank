package com.intuit.tank.tools.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.data.TestStep;
import com.intuit.tank.tools.debugger.TankConfigPin;
import com.sun.net.httpserver.HttpServer;

import org.mockito.MockedStatic;

import picocli.CommandLine;

public class HeadlessDebuggerCliTest {

    private static final String HEADERS_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<headers xmlns=\"urn:wats/domain/agent/v1\"><headers>"
            + "<header><key>intuit_test</key><value>TtoPerf_QaController</value></header>"
            + "</headers></headers>";

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();
    private final Map<String, String> responses = new ConcurrentHashMap<>();

    @TempDir
    Path reportDir;

    @BeforeAll
    public static void loadTankConfig() throws IOException {
        StableTankConfig.load();
    }

    private int run(String... args) {
        CommandLine cmd = HeadlessDebuggerCli.newCommandLine();
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(err));
        try {
            return cmd.execute(args);
        } finally {
            // a run that never reaches quit() leaves its working dir behind
            TankConfigPin.deleteCurrentWorkingDirAtExit();
        }
    }

    @Test
    public void helpListsOptionsAndExitCodes() {
        assertEquals(0, run("--help"));
        String usage = out.toString();
        assertTrue(usage.contains("java -jar Tank-Debugger-all.jar --headless"));
        assertTrue(usage.contains("-h, --host"));
        assertTrue(usage.contains("-p, --project"));
        assertTrue(usage.contains("-t, --token"));
        assertTrue(usage.contains("Exit codes:"));
        assertTrue(usage.contains("The script failed the hostname replacement check"));
        assertTrue(usage.contains("The run could not be started or did not finish"));
    }

    @Test
    public void versionPrintsBuildVersionAndGitCommit() {
        assertEquals(0, run("--version"));
        assertTrue(out.toString().contains("Tank Debugger"));
        assertTrue(out.toString().contains("git commit"));
    }

    @Test
    public void missingArgumentsExitWithInvalidArguments() {
        assertEquals(HeadlessDebuggerCli.EXIT_INVALID_ARGUMENTS, run("-h=http://localhost:8080/tank"));
        assertTrue(err.toString().contains("Missing required"), err.toString());
    }

    @Test
    public void missingTokenExitsWithInvalidArguments() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("TANK_TOKEN") == null, "TANK_TOKEN is set here");
        assertEquals(HeadlessDebuggerCli.EXIT_INVALID_ARGUMENTS, run("-h=http://x", "-p=1"));
        assertTrue(err.toString().contains("or set TANK_TOKEN"), err.toString());
    }

    @Test
    public void unreachableTankExitsWithTankApiError() {
        assertEquals(HeadlessDebuggerCli.EXIT_TANK_API_ERROR, run("-h=http://localhost:1/tank", "-p=1", "-t=tok"));
    }

    @Test
    public void nonNumericProjectExitsWithInvalidArguments() {
        assertEquals(HeadlessDebuggerCli.EXIT_INVALID_ARGUMENTS, run("-h=http://x", "-p=abc", "-t=tok"));
    }

    @Test
    public void unfilteredScriptExitsWithHostnameCheckFailed() throws Exception {
        List<TestStep> steps = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            steps.add(HeadlessDebuggerSetupTest.request("https://prod.example.com/" + i));
        }
        HttpServer tank = tank(Map.of());
        try {
            serve(HeadlessDebuggerSetupTest.script("p", null, steps));

            assertEquals(HeadlessDebuggerCli.EXIT_HOSTNAME_CHECK_FAILED,
                    HeadlessDebuggerCli.run(new String[] { "-h=" + url(tank), "-p=1", "-t=tok" }));
            // a run that stops before it starts still removes its working dir
            assertFalse(new File(System.getProperty("WATS_PROPERTIES")).exists());
        } finally {
            tank.stop(0);
        }
    }

    @Test
    public void completedRunExitsOkAndWritesTheReport() throws Exception {
        HttpServer tank = tank(Map.of("/app/start", "started"));
        String userDir = System.getProperty("user.dir");
        // the run writes validation-report.json to the working directory
        System.setProperty("user.dir", reportDir.toString());
        try {
            int port = tank.getAddress().getPort();
            serve(HeadlessDebuggerSetupTest.script("p", null,
                    List.of(HeadlessDebuggerSetupTest.target(port, "#{host}/start", "/app/start"))));

            assertEquals(HeadlessDebuggerCli.EXIT_OK,
                    HeadlessDebuggerCli.run(new String[] { "-h=" + url(tank), "-p=1", "-t=tok" }));

            String report = Files.readString(reportDir.resolve("validation-report.json"));
            assertTrue(report.contains("\"successCount\" : 1"));
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    @Test
    public void runThatCannotStartExitsWithRunFailed() throws Exception {
        HttpServer tank = tank(Map.of("/app/start", "started"));
        String userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", reportDir.toString());
        try (MockedStatic<APITestHarness> harness = mockStatic(APITestHarness.class)) {
            // with no harness to run on, the run never starts
            harness.when(APITestHarness::getInstance).thenThrow(new IllegalStateException("no harness"));
            int port = tank.getAddress().getPort();
            serve(HeadlessDebuggerSetupTest.script("p", null,
                    List.of(HeadlessDebuggerSetupTest.target(port, "#{host}/start", "/app/start"))));

            assertEquals(HeadlessDebuggerCli.EXIT_RUN_FAILED,
                    HeadlessDebuggerCli.run(new String[] { "-h=" + url(tank), "-p=1", "-t=tok" }));
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    @Test
    public void scriptWithoutStepsExitsOk() throws Exception {
        HttpServer tank = tank(Map.of());
        String userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", reportDir.toString());
        try {
            serve(HeadlessDebuggerSetupTest.script("p", null, List.of()));

            // there is nothing to run, which is not a failure to run
            assertEquals(HeadlessDebuggerCli.EXIT_OK,
                    HeadlessDebuggerCli.run(new String[] { "-h=" + url(tank), "-p=1", "-t=tok" }));
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    @Test
    public void helpListsTheSourcesAndRunOptions() {
        assertEquals(0, run("--help"));
        String usage = out.toString();
        assertTrue(usage.contains("--script-id"));
        assertTrue(usage.contains("--script-file"));
        assertTrue(usage.contains("--var"));
        assertTrue(usage.contains("--stop-at-step"));
        assertTrue(usage.contains("--allow-unfiltered"));
    }

    @Test
    public void projectAndScriptTogetherAreInvalid() {
        assertEquals(HeadlessDebuggerCli.EXIT_INVALID_ARGUMENTS,
                run("-h=http://x", "-p=1", "--script-id=2", "-t=tok"));
        assertTrue(err.toString().contains("mutually exclusive"));
    }

    @Test
    public void stopAtStepBelowOneIsInvalid() {
        assertEquals(HeadlessDebuggerCli.EXIT_INVALID_ARGUMENTS,
                run("-h=http://x", "-p=1", "-t=tok", "--stop-at-step=0"));
        assertTrue(err.toString().contains("--stop-at-step must be 1 or more"));
    }

    @Test
    public void unreadableScriptFileExitsWithTankApiError() {
        assertEquals(HeadlessDebuggerCli.EXIT_TANK_API_ERROR,
                run("-h=http://x", "-t=tok", "--script-file=" + reportDir.resolve("missing.xml")));
    }

    @Test
    public void savedScriptRunsWithoutAProjectAndWithCommandLineVariables() throws Exception {
        HttpServer tank = tank(Map.of("/app/start", "started"));
        String userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", reportDir.toString());
        try {
            int port = tank.getAddress().getPort();
            // the path only resolves when --var sets the variable
            responses.put("/v2/scripts/harness/download/7", HeadlessDebuggerSetupTest.script("s", null,
                    List.of(HeadlessDebuggerSetupTest.target(port, "#{host}/start", "/app/#{page}"))));

            assertEquals(HeadlessDebuggerCli.EXIT_OK, HeadlessDebuggerCli.run(new String[] {
                    "-h=" + url(tank), "--script-id=7", "-t=tok", "--var", "page=start" }));

            String report = Files.readString(reportDir.resolve("validation-report.json"));
            assertTrue(report.contains("\"successCount\" : 1"), report);
            assertTrue(report.contains("\"source\" : \"script\""), report);
            assertTrue(report.contains("\"scriptId\" : 7"), report);
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    @Test
    public void scriptFileRunsWithoutDownloadingAScript() throws Exception {
        HttpServer tank = tank(Map.of("/app/start", "started"));
        String userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", reportDir.toString());
        try {
            int port = tank.getAddress().getPort();
            Path file = reportDir.resolve("script_H.xml");
            Files.writeString(file, HeadlessDebuggerSetupTest.script("f", null,
                    List.of(HeadlessDebuggerSetupTest.target(port, "#{host}/start", "/app/start"))));

            assertEquals(HeadlessDebuggerCli.EXIT_OK, HeadlessDebuggerCli.run(new String[] {
                    "-h=" + url(tank), "--script-file=" + file, "-t=tok" }));

            String report = Files.readString(reportDir.resolve("validation-report.json"));
            assertTrue(report.contains("\"successCount\" : 1"), report);
            assertTrue(report.contains("\"source\" : \"file\""), report);
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    @Test
    public void allowUnfilteredRunsAnUnfilteredScriptAndStopAtStepEndsItEarly() throws Exception {
        HttpServer tank = tank(Map.of("/app/0", "zero", "/app/1", "one"));
        String userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", reportDir.toString());
        try {
            int port = tank.getAddress().getPort();
            List<TestStep> steps = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                // no #{...} in the labels, so the hostname check fails
                steps.add(HeadlessDebuggerSetupTest.target(port, "http://localhost/" + i, "/app/" + i));
            }
            serve(HeadlessDebuggerSetupTest.script("p", null, steps));

            assertEquals(HeadlessDebuggerCli.EXIT_OK, HeadlessDebuggerCli.run(new String[] {
                    "-h=" + url(tank), "-p=1", "-t=tok", "--allow-unfiltered", "--stop-at-step=2" }));

            String report = Files.readString(reportDir.resolve("validation-report.json"));
            assertTrue(report.contains("\"successCount\" : 2"), report);
            assertTrue(report.contains("\"failureCount\" : 0"), report);
            assertTrue(report.contains("\"totalSteps\" : 2"), report);
            assertTrue(report.contains("\"stopAtStep\" : 2"), report);
        } finally {
            System.setProperty("user.dir", userDir);
            tank.stop(0);
        }
    }

    /** A loopback Tank controller (and request target) answering the given paths, and 404 for anything else */
    private HttpServer tank(Map<String, String> extra) throws IOException {
        responses.put("/v2/agent/headers", HEADERS_XML);
        responses.putAll(extra);
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = responses.getOrDefault(exchange.getRequestURI().getPath(), "").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(body.length == 0 ? 404 : 200, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private void serve(String scriptXml) {
        responses.put("/v2/projects/1", "{\"id\":1,\"name\":\"p\",\"variables\":[]}");
        responses.put("/v2/projects/download/1", scriptXml);
    }

    private static String url(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }
}
