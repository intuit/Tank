package com.intuit.tank.tools.headless;

/*
 * #%L
 * Intuit Tank Headless Agent Debugger
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import picocli.CommandLine;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.IVersionProvider;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * Command line entry point. The exit codes are a stable contract for callers such as Jenkins.
 */
@Command(name = "java -jar Tank-Debugger-all.jar --headless",
        description = { "Replays a Tank project, a saved script or a harness XML file, and writes the step results to "
                + "output.log and validation-report.json in the current directory." },
        versionProvider = HeadlessDebuggerCli.BuildVersion.class,
        sortOptions = false,
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
                "0:The run finished. Check output.log for the result",
                "1:The script failed the hostname replacement check (not filtered for production)",
                "2:Invalid command line arguments",
                "3:Could not get the project or script from Tank, or read the script file",
                "4:The run could not be started or did not finish" })
public class HeadlessDebuggerCli implements Callable<Integer> {

    public static final int EXIT_OK = 0;
    public static final int EXIT_HOSTNAME_CHECK_FAILED = 1;
    public static final int EXIT_INVALID_ARGUMENTS = 2;
    public static final int EXIT_TANK_API_ERROR = 3;
    public static final int EXIT_RUN_FAILED = 4;

    private static final Logger LOG = LogManager.getLogger(HeadlessDebuggerCli.class);

    @Option(names = { "-h", "--host" }, required = true, paramLabel = "<controller_base_url>",
            description = "The url of the Tank controller to get the project from.")
    private String url;

    @ArgGroup(exclusive = true, multiplicity = "1")
    private Source source;

    /** What to replay: exactly one of these */
    static class Source {
        @Option(names = { "-p", "--project" }, required = true, paramLabel = "<projectId>",
                description = "The id of the Tank project whose script to run, with the project's variables.")
        Integer projectId;

        @Option(names = "--script-id", required = true, paramLabel = "<scriptId>",
                description = "The id of a saved Tank script to run without a project. Set its variables with --var.")
        Integer scriptId;

        @Option(names = "--script-file", required = true, paramLabel = "<file>",
                description = "A harness XML file to run, as GET /v2/scripts/harness/download/{id} returns it.")
        Path scriptFile;
    }

    @Option(names = "--var", paramLabel = "<name=value>", mapFallbackValue = "",
            description = "A variable to add, or to set over the project's. Repeat it for more.")
    private Map<String, String> variables = new LinkedHashMap<>();

    @Option(names = "--stop-at-step", paramLabel = "<n>",
            description = "Run steps 1 to n only. The rest are neither run nor reported.")
    private Integer stopAtStep;

    @Option(names = "--allow-unfiltered",
            description = "Run a script that fails the hostname replacement check, with a warning, instead of exiting with 1.")
    private boolean allowUnfiltered;

    @Spec
    private CommandSpec spec;

    @Option(names = { "-t", "--token" }, paramLabel = "<token>", defaultValue = "${env:TANK_TOKEN}",
            description = "Tank API token used to connect to the controller. Defaults to the TANK_TOKEN environment "
                    + "variable, which keeps the token out of the process list.")
    private String token;

    @Option(names = "--help", usageHelp = true, description = "Show this help and exit.")
    private boolean help;

    @Option(names = "--version", versionHelp = true, description = "Show the build version and git commit, then exit.")
    private boolean version;

    static CommandLine newCommandLine() {
        return new CommandLine(new HeadlessDebuggerCli()); // picocli exits 2 on invalid input
    }

    public static int run(String[] args) {
        return newCommandLine().execute(args);
    }

    @Override
    public Integer call() throws InterruptedException {
        if (token == null || token.isBlank()) {
            throw new ParameterException(spec.commandLine(), "Missing required option: '--token=<token>' (or set TANK_TOKEN)");
        }
        if (stopAtStep != null && stopAtStep < 1) {
            throw new ParameterException(spec.commandLine(), "--stop-at-step must be 1 or more");
        }
        if (source.scriptFile != null && !Files.isReadable(source.scriptFile)) {
            LOG.error("Cannot read the script file " + source.scriptFile);
            return EXIT_TANK_API_ERROR;
        }
        LOG.info("Headless Agent Debugger - STARTING EXECUTION");

        HeadlessDebuggerSetup runner = new HeadlessDebuggerSetup(new HeadlessRunOptions(url, token, source.projectId,
                source.scriptId, source.scriptFile, variables, stopAtStep, allowUnfiltered));
        if (runner.isHostnameCheckFailed()) {
            runner.deleteWorkingDir();
            return EXIT_HOSTNAME_CHECK_FAILED;
        }
        if (!runner.isReady()) {
            runner.deleteWorkingDir();
            return EXIT_TANK_API_ERROR;
        }
        try {
            runner.start();
            Thread running = runner.getRunningThread();
            if (running != null) {
                running.join();
            } else if (!runner.getSteps().isEmpty()) {
                // a script with no steps has nothing to run; one with steps should have started
                LOG.error("Error running headless debugger: the run did not start");
                return EXIT_RUN_FAILED;
            }
        } catch (Exception e) {
            LOG.error("Error running headless debugger: " + e.getMessage(), e);
            return EXIT_RUN_FAILED;
        } finally {
            runner.stop();
            runner.quit();
        }
        return EXIT_OK;
    }

    /** Reads the version and git commit that the build wrote into the jar. */
    public static class BuildVersion implements IVersionProvider {
        @Override
        public String[] getVersion() throws IOException {
            Properties props = new Properties();
            try (InputStream in = HeadlessDebuggerCli.class.getResourceAsStream("/debugger-build.properties")) {
                if (in != null) {
                    props.load(in);
                }
            }
            return new String[] {
                    "Tank Debugger " + props.getProperty("git.build.version", "unknown"),
                    "git commit " + props.getProperty("git.commit.id.abbrev", "unknown")
                            + ("true".equals(props.getProperty("git.dirty")) ? " (dirty)" : "") };
        }
    }
}
