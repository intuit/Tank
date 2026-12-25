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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Replays scripts with the headless debugger, one process per run: the agent harness is a JVM-wide singleton, so runs
 * cannot share a JVM. Each run has its own directory under runs/, where the debugger writes output.log,
 * validation-report.json and debugger.log, and this class adds run.json, console.log and exit.code.
 */
public class ReplayManager {

    private static final Logger LOG = LoggerFactory.getLogger(ReplayManager.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** debugger.log lines every run writes, which say nothing about the script */
    private static final List<java.util.regex.Pattern> LOG_NOISE = List.of(
            java.util.regex.Pattern.compile("Child configuration with key \\S+ has no entry in config file"));

    /** Exit code recorded when a run was stopped for taking longer than its timeout, or cancelled */
    public static final int EXIT_TIMEOUT = 124;
    public static final int EXIT_CANCELLED = 130;
    /** Exit code recorded when the debugger could not be started at all */
    public static final int EXIT_LAUNCH_FAILED = 127;

    /** What to replay; exactly one of projectId, scriptId and scriptFile is set */
    public record ReplaySpec(Integer projectId, Integer scriptId, Path scriptFile, Map<String, String> variables,
            Integer stopAtStep, boolean allowUnfiltered, int timeoutSeconds) {

        public ReplaySpec {
            int sources = (projectId != null ? 1 : 0) + (scriptId != null ? 1 : 0) + (scriptFile != null ? 1 : 0);
            if (sources != 1) {
                throw new IllegalArgumentException("Give exactly one of project_id, script_id and script_file");
            }
            if (stopAtStep != null && stopAtStep < 1) {
                throw new IllegalArgumentException("stop_at_step must be 1 or more");
            }
            if (timeoutSeconds < 1) {
                throw new IllegalArgumentException("timeout_seconds must be 1 or more");
            }
            variables = variables == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(variables));
        }

        String source() {
            if (projectId != null) {
                return "project " + projectId;
            }
            return scriptId != null ? "script " + scriptId : "file " + scriptFile;
        }

        /** The debugger's arguments after the jar; the token goes in the environment, not here */
        List<String> debuggerArgs(String tankUrl) {
            List<String> args = new ArrayList<>();
            args.add("--headless");
            args.add("-h=" + tankUrl);
            if (projectId != null) {
                args.add("-p=" + projectId);
            } else if (scriptId != null) {
                args.add("--script-id=" + scriptId);
            } else {
                args.add("--script-file=" + scriptFile.toAbsolutePath());
            }
            variables.forEach((k, v) -> {
                args.add("--var");
                args.add(k + "=" + v);
            });
            if (stopAtStep != null) {
                args.add("--stop-at-step=" + stopAtStep);
            }
            if (allowUnfiltered) {
                args.add("--allow-unfiltered");
            }
            return args;
        }
    }

    /** Builds the command line for a run */
    @FunctionalInterface
    public interface Launcher {
        List<String> command(ReplaySpec spec) throws IOException;
    }

    private static final class Run {
        final String id;
        final Path dir;
        final String source;
        final Instant started = Instant.now();
        final CompletableFuture<Integer> exit = new CompletableFuture<>();
        volatile String state = "queued";
        volatile Process process;
        volatile boolean cancelled;
        volatile Instant finished;

        Run(String id, Path dir, String source) {
            this.id = id;
            this.dir = dir;
            this.source = source;
        }
    }

    private final Path runsDir;
    private final Launcher launcher;
    private final Map<String, String> environment;
    private final Semaphore slots;
    private final JsonMapper mapper;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "tank-replay");
        t.setDaemon(true);
        return t;
    });

    /**
     * @param environment
     *            added to each run's environment, such as TANK_TOKEN
     * @param maxParallel
     *            how many runs may go at once; the rest wait their turn
     */
    public ReplayManager(Path runsDir, Launcher launcher, Map<String, String> environment, int maxParallel, JsonMapper mapper) {
        this.runsDir = runsDir.toAbsolutePath().normalize();
        this.launcher = launcher;
        this.environment = Map.copyOf(environment);
        this.slots = new Semaphore(maxParallel, true);
        this.mapper = mapper;
    }

    /** Starts a run in the background and returns its id at once */
    public String start(ReplaySpec spec) throws IOException {
        if (spec.scriptFile() != null && !Files.isReadable(spec.scriptFile())) {
            throw new IllegalArgumentException("Cannot read " + spec.scriptFile());
        }
        String id = LocalDateTime.now().format(STAMP) + "-" + UUID.randomUUID().toString().substring(0, 8);
        Path dir = runsDir.resolve(id);
        Files.createDirectories(dir);
        ObjectNode meta = mapper.createObjectNode();
        meta.put("runId", id);
        meta.put("source", spec.source());
        meta.put("started", Instant.now().toString());
        meta.set("variables", mapper.valueToTree(spec.variables()));
        if (spec.stopAtStep() != null) {
            meta.put("stopAtStep", spec.stopAtStep());
        }
        meta.put("allowUnfiltered", spec.allowUnfiltered());
        Files.writeString(dir.resolve("run.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(meta));

        Run run = new Run(id, dir, spec.source());
        runs.put(id, run);
        executor.submit(() -> execute(run, spec));
        return id;
    }

    private void execute(Run run, ReplaySpec spec) {
        int code;
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finish(run, EXIT_CANCELLED);
            return;
        }
        try {
            if (run.cancelled) {
                code = EXIT_CANCELLED;
            } else {
                code = runProcess(run, spec);
            }
        } catch (Exception e) {
            LOG.warn("Replay {} could not run: {}", run.id, e.toString());
            appendConsole(run, "Could not start the debugger: " + e);
            code = EXIT_LAUNCH_FAILED;
        } finally {
            slots.release();
        }
        finish(run, code);
    }

    private int runProcess(Run run, ReplaySpec spec) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(launcher.command(spec))
                .directory(run.dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(run.dir.resolve("console.log").toFile());
        builder.environment().putAll(environment);
        run.state = "running";
        Process process = builder.start();
        run.process = process;
        if (!process.waitFor(spec.timeoutSeconds(), TimeUnit.SECONDS)) {
            stop(process);
            appendConsole(run, "Stopped after the " + spec.timeoutSeconds() + " second timeout");
            return EXIT_TIMEOUT;
        }
        return run.cancelled ? EXIT_CANCELLED : process.exitValue();
    }

    private static void stop(Process process) throws InterruptedException {
        process.destroy();
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
        }
    }

    private void finish(Run run, int code) {
        try {
            Files.writeString(run.dir.resolve("exit.code"), Integer.toString(code));
        } catch (IOException e) {
            LOG.warn("Cannot write exit.code for {}: {}", run.id, e.toString());
        }
        run.finished = Instant.now();
        run.state = "finished";
        run.exit.complete(code);
    }

    private static void appendConsole(Run run, String line) {
        try {
            Files.writeString(run.dir.resolve("console.log"), line + System.lineSeparator(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            // best effort
        }
    }

    /** Stops a queued or running run */
    public boolean cancel(String id) throws InterruptedException {
        Run run = runs.get(id);
        if (run == null || run.exit.isDone()) {
            return false;
        }
        run.cancelled = true;
        Process process = run.process;
        if (process != null) {
            stop(process);
        }
        return true;
    }

    /** Waits up to waitSeconds for the run to finish, then describes it */
    public ObjectNode status(String id, int waitSeconds, int maxFailures) throws IOException, InterruptedException {
        Path dir = runDir(id);
        Run run = runs.get(id);
        if (run != null && waitSeconds > 0) {
            try {
                run.exit.get(waitSeconds, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                // still going: report it as it is
            } catch (java.util.concurrent.ExecutionException e) {
                // finish() never completes exceptionally
            }
        }
        ObjectNode out = mapper.createObjectNode();
        out.put("runId", id);
        JsonNode meta = readJson(dir.resolve("run.json"));
        if (meta != null) {
            out.set("source", meta.get("source"));
            out.set("started", meta.get("started"));
        }
        Integer exit = readExit(dir);
        String state = exit != null ? "finished" : run != null ? run.state : "unknown (the MCP server restarted during the run)";
        out.put("state", state);
        if (run != null) {
            Instant end = run.finished != null ? run.finished : Instant.now();
            out.put("elapsedSeconds", Duration.between(run.started, end).toSeconds());
        }
        out.put("dir", dir.toString());
        if (exit == null) {
            return out;
        }
        out.put("exitCode", exit);
        out.put("exitMeaning", exitMeaning(exit));
        JsonNode report = readJson(dir.resolve("validation-report.json"));
        if (report != null) {
            out.set("summary", report.get("summary"));
            describeFailures(report, out, maxFailures);
        }
        ArrayNode warnings = logWarnings(dir.resolve("debugger.log"), 8);
        if (!warnings.isEmpty()) {
            out.set("debuggerLogWarnings", warnings);
        }
        out.put("verdict", verdict(exit, out));
        if (exit != 0 && report == null) {
            out.put("consoleTail", tail(dir.resolve("console.log"), 1500));
        }
        return out;
    }

    private static String verdict(int exit, ObjectNode out) {
        if (exit == 1) {
            return "FAIL (the script failed the hostname replacement check: it is not filtered; rerun with allow_unfiltered to replay it anyway)";
        }
        if (exit != 0) {
            return "ERROR (" + exitMeaning(exit) + ")";
        }
        int failures = out.path("failedSteps").size();
        if (failures > 0 || out.path("summary").path("failureCount").asInt(0) > 0) {
            return "FAIL";
        }
        return out.has("debuggerLogWarnings") || out.has("countMismatch") ? "PASS WITH WARNINGS" : "PASS";
    }

    static String exitMeaning(int exit) {
        return switch (exit) {
            case 0 -> "the run finished";
            case 1 -> "the script failed the hostname replacement check (not filtered for production)";
            case 2 -> "invalid debugger arguments";
            case 3 -> "could not get the project or script from Tank, or read the script file";
            case 4 -> "the run could not be started or did not finish";
            case EXIT_TIMEOUT -> "stopped at the timeout";
            case EXIT_CANCELLED -> "cancelled";
            case EXIT_LAUNCH_FAILED -> "the debugger could not be started";
            default -> "the debugger exited with " + exit;
        };
    }

    /** Groups failed step results by step number, with what is needed to diagnose each */
    private void describeFailures(JsonNode report, ObjectNode out, int maxFailures) {
        Map<Integer, ObjectNode> groups = new LinkedHashMap<>();
        int failedResults = 0;
        for (JsonNode step : report.path("steps")) {
            if (!step.path("success").isBoolean() || step.path("success").asBoolean()) {
                continue;
            }
            failedResults++;
            int n = step.path("stepIndex").asInt();
            ObjectNode group = groups.get(n);
            if (group != null) {
                group.put("occurrences", group.get("occurrences").asInt() + 1);
                continue;
            }
            group = mapper.createObjectNode();
            group.put("n", n);
            group.put("occurrences", 1);
            group.set("info", step.get("info"));
            JsonNode request = step.path("request");
            if (!request.isMissingNode()) {
                group.set("method", request.get("method"));
                group.set("url", request.get("url"));
            }
            JsonNode response = step.path("response");
            if (!response.isMissingNode()) {
                group.set("httpCode", response.get("httpCode"));
                group.set("httpMessage", response.get("httpMessage"));
            } else {
                group.put("httpCode", "no response");
            }
            ArrayNode errors = group.putArray("errors");
            for (JsonNode error : step.path("errors")) {
                ObjectNode e = errors.addObject();
                e.set("message", error.get("message"));
                e.set("validation", error.has("rawValidation") ? error.get("rawValidation") : error.get("interpretedValidation"));
            }
            JsonNode changes = step.path("variableChanges");
            if (changes.isObject()) {
                ArrayNode names = group.putArray("variablesChanged");
                changes.propertyNames().forEach(names::add);
            }
            groups.put(n, group);
        }
        ArrayNode failed = out.putArray("failedSteps");
        groups.values().stream().limit(maxFailures).forEach(failed::add);
        if (groups.size() > maxFailures) {
            out.put("moreFailedSteps", groups.size() - maxFailures);
        }
        int reported = report.path("summary").path("failureCount").asInt(failedResults);
        if (reported != failedResults) {
            out.put("countMismatch", "summary.failureCount is " + reported + " but " + failedResults
                    + " step results have success=false");
        }
    }

    /** Every result recorded for step n (a looping script runs a step more than once), bodies cut to maxChars */
    public ObjectNode step(String id, int n, int maxChars) throws IOException {
        JsonNode report = readJson(runDir(id).resolve("validation-report.json"));
        if (report == null) {
            throw new IllegalArgumentException("Run " + id + " has no validation-report.json (yet)");
        }
        ObjectNode out = mapper.createObjectNode();
        out.put("runId", id);
        JsonNode meta = readJson(runDir(id).resolve("run.json"));
        if (meta != null) {
            out.set("source", meta.get("source"));
            out.set("started", meta.get("started"));
        }
        out.put("n", n);
        ArrayNode results = out.putArray("results");
        int total = 0;
        for (JsonNode step : report.path("steps")) {
            if (step.path("stepIndex").asInt() != n) {
                continue;
            }
            total++;
            if (results.size() < 3) {
                ObjectNode copy = ((ObjectNode) step).deepCopy();
                trimBody(copy.path("request"), maxChars);
                trimBody(copy.path("response"), maxChars);
                results.add(copy);
            }
        }
        out.put("resultCount", total);
        if (total == 0) {
            out.put("note", "No result for step " + n + ": it was not reached, or it is past stop_at_step");
        }
        return out;
    }

    private void trimBody(JsonNode node, int maxChars) {
        if (node instanceof ObjectNode o && o.path("body").isString()) {
            o.put("body", TankApi.abbreviate(o.get("body").asString(), maxChars));
        }
    }

    /** The most recent runs, newest first, including runs from earlier sessions still on disk */
    public ArrayNode list(int limit) throws IOException {
        ArrayNode out = mapper.createArrayNode();
        if (!Files.isDirectory(runsDir)) {
            return out;
        }
        try (Stream<Path> dirs = Files.list(runsDir)) {
            for (Path dir : dirs.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .limit(limit).toList()) {
                String id = dir.getFileName().toString();
                ObjectNode line = out.addObject();
                line.put("runId", id);
                JsonNode meta = readJson(dir.resolve("run.json"));
                if (meta != null) {
                    line.set("source", meta.get("source"));
                }
                Integer exit = readExit(dir);
                Run run = runs.get(id);
                line.put("state", exit != null ? "finished" : run != null ? run.state : "unknown");
                if (exit != null) {
                    line.put("exitCode", exit);
                    JsonNode summary = Optional.ofNullable(readJson(dir.resolve("validation-report.json")))
                            .map(r -> r.get("summary")).orElse(null);
                    if (summary != null) {
                        line.set("successCount", summary.get("successCount"));
                        line.set("failureCount", summary.get("failureCount"));
                    }
                }
            }
        }
        return out;
    }

    /** Paths of the run's files, for a person to open */
    public ObjectNode artifacts(String id) throws IOException {
        Path dir = runDir(id);
        ObjectNode out = mapper.createObjectNode();
        out.put("dir", dir.toString());
        for (String name : List.of("output.log", "validation-report.json", "debugger.log", "console.log", "run.json")) {
            Path file = dir.resolve(name);
            if (Files.exists(file)) {
                out.put(name, file.toString());
            }
        }
        return out;
    }

    private Path runDir(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Not a run id: " + id);
        }
        Path dir = runsDir.resolve(id);
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("No run " + id);
        }
        return dir;
    }

    private JsonNode readJson(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return mapper.readTree(Files.readString(file));
        } catch (RuntimeException e) {
            return null; // being written, or cut short
        }
    }

    private static Integer readExit(Path dir) throws IOException {
        Path file = dir.resolve("exit.code");
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Integer.parseInt(Files.readString(file).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Distinct WARN and ERROR lines, so the model can tell whether they mattered */
    private ArrayNode logWarnings(Path log, int max) throws IOException {
        ArrayNode out = mapper.createArrayNode();
        if (!Files.isRegularFile(log)) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        try (Stream<String> lines = Files.lines(log)) {
            lines.filter(l -> l.contains(" WARN ") || l.contains(" ERROR "))
                    .filter(l -> LOG_NOISE.stream().noneMatch(p -> p.matcher(l).find()))
                    // drop the timestamp so repeats collapse
                    .map(l -> l.replaceFirst("^\\S+\\s+\\S+\\s+\\S+\\s+", "").trim())
                    .forEach(l -> {
                        if (seen.size() < max) {
                            seen.add(TankApi.abbreviate(l, 300));
                        }
                    });
        } catch (java.io.UncheckedIOException e) {
            // not text; skip
        }
        seen.forEach(out::add);
        return out;
    }

    private static String tail(Path file, int chars) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        String text = Files.readString(file);
        return text.length() <= chars ? text : "..." + text.substring(text.length() - chars);
    }

    public void shutdown() {
        runs.values().forEach(run -> {
            Process p = run.process;
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
            }
        });
        executor.shutdownNow();
    }

    /** The default launcher: this JVM's java running the debugger jar */
    public static Launcher debuggerLauncher(String tankUrl, DebuggerJar jar) {
        String java = ProcessHandle.current().info().command().orElse("java");
        return spec -> {
            List<String> command = new ArrayList<>(List.of(java, "-jar", jar.path().toString()));
            command.addAll(spec.debuggerArgs(tankUrl));
            return command;
        };
    }

    /** The debugger jar: TANK_DEBUGGER_JAR, or downloaded from the controller once per server session */
    public static final class DebuggerJar {
        private final Path configured;
        private final Path cache;
        private final TankApi api;
        private volatile boolean downloaded;

        public DebuggerJar(Path configured, Path cache, TankApi api) {
            this.configured = configured;
            this.cache = cache;
            this.api = api;
        }

        public synchronized Path path() throws IOException {
            if (configured != null) {
                if (!Files.isRegularFile(configured)) {
                    throw new IOException("TANK_DEBUGGER_JAR is not a file: " + configured);
                }
                return configured;
            }
            if (!downloaded) {
                // fetch it once per session, so it matches the controller it replays against
                api.download("/v2/tools/debugger", cache);
                downloaded = true;
            }
            return cache;
        }
    }
}
