package com.intuit.tank.harness;

/*
 * #%L
 * Intuit Tank Agent (apiharness)
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.zip.GZIPInputStream;

import com.intuit.tank.http.TankHttpClient;
import com.intuit.tank.vm.api.enumerated.*;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.time.DateUtils;
import org.apache.http.HttpHeaders;
import org.apache.http.entity.ContentType;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.message.ObjectMessage;

import com.intuit.tank.vm.vmManager.models.CloudVmStatus;
import com.intuit.tank.vm.vmManager.models.VMStatus;
import com.intuit.tank.vm.vmManager.models.ValidationStatus;
import com.intuit.tank.harness.data.HDTestPlan;
import com.intuit.tank.harness.data.HDWorkload;
import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.logging.LogEventType;
import com.intuit.tank.logging.LoggingProfile;
import com.intuit.tank.reporting.api.DummyResultsReporter;
import com.intuit.tank.reporting.api.ResultsReporter;
import com.intuit.tank.reporting.factory.ReportingFactory;
import com.intuit.tank.results.TankResult;
import com.intuit.tank.vm.agent.messages.AgentData;
import com.intuit.tank.vm.agent.messages.AgentTestStartData;
import com.intuit.tank.vm.agent.messages.DataFileRequest;
import com.intuit.tank.vm.agent.messages.WatsAgentStatusResponse;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.vm.settings.TankConfig;
import tools.jackson.databind.json.JsonMapper;

public class APITestHarness {
    private static final Logger LOG = LogManager.getLogger(APITestHarness.class);
    // Apache HttpClient 3.1 was removed; jobs saved with it run on the Apache HttpClient 5 client instead
    private static final String REMOVED_HTTPCLIENT3_CLASS = "com.intuit.tank.httpclient3.TankHttpClient3";
    private static final String HTTPCLIENT5_CLASS = "com.intuit.tank.httpclient5.TankHttpClient5";
    private static final int[] FIBONACCI = new int[] { 1, 1, 2, 3, 5, 8, 13 };
    private static final String SCRIPT_FILE = "script.xml";
    // the controller waits 30 seconds for an agent to answer a reload
    private static final Duration RELOAD_DOWNLOAD_TIMEOUT = Duration.ofSeconds(20);
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    public static final int POLL_INTERVAL = 15000;

    private static APITestHarness instance;

    private AgentRunData agentRunData;

    private final HttpClient client = HttpClient.newHttpClient();

    private String testPlans = "";
    private String instanceId;
    private int currentNumThreads = 0;
    private long startTime = 0;
    private int capacity = -1;
    private boolean DEBUG = false;

    private boolean logTiming = true;
    private boolean isLocal = true;
    // read by the command threads that ask for a script reload
    private volatile boolean started = false;
    private AgentCommand cmd = AgentCommand.run;
    private ArrayList<Thread> sessionThreads = new ArrayList<>();
    private CountDownLatch doneSignal;
    private Semaphore semaphore;
    private boolean loggedSimTime;
    private volatile boolean simulationTimeMet = false;
    private int currentUsers = 0;
    private Vector<TankResult> results = new Vector<TankResult>();
    private ValidationStatus validationFailures;
    private TankConfig tankConfig;
    private UserTracker userTracker = new UserTracker();
    private FlowController flowControllerTemplate;
    private TPSMonitor tpsMonitor;
    private ResultsReporter resultsReporter;
    private String tankHttpClientClass;
    private volatile AgentCommandWebSocketServer commandWebSocketServer;
    // where the script came from, kept so a reload can fetch it again
    private volatile String scriptUrl;
    private volatile String controllerToken;

    private Date send = new Date();
    private final Object sendLock = new Object();
    private static final int interval = 15; // SECONDS

    /**
     * 
     * @return
     */
    public static APITestHarness getInstance() {
        if (instance == null) {
            instance = new APITestHarness();
        }
        return instance;
    }

    public static void destroyCurrentInstance() {
        instance = null;
    }

    private APITestHarness() {
        tankConfig = new TankConfig();
        validationFailures = new ValidationStatus();
        setFlowControllerTemplate(new DefaultFlowController());
        agentRunData = new AgentRunData();
    }

    /**
     * @param args
     */
    public static void main(String[] args) {

        if (args.length < 1) {
            usage();
            return;
        }

        HostInfo hostInfo = new HostInfo();
        ThreadContext.put("jobId", AmazonUtil.getJobId());
        ThreadContext.put("projectName", AmazonUtil.getProjectName());
        ThreadContext.put("instanceId", AmazonUtil.getInstanceId());
        ThreadContext.put("publicIp", hostInfo.getPublicIp());
        ThreadContext.put("location", AmazonUtil.getZone());
        ThreadContext.put("httpHost", AmazonUtil.getControllerBaseUrl());
        ThreadContext.put("loggingProfile", AmazonUtil.getLoggingProfile().getDisplayName());
        ThreadContext.put("useEips", String.valueOf(AmazonUtil.usingEip()));
        ThreadContext.put("stopBehavior", AmazonUtil.getStopBehavior().getDisplay());

        getInstance().initializeFromArgs(args);
    }

    private void initializeFromArgs(String[] args) {
        String controllerBase = null;
        String token = null;
        boolean jobFromArgs = false;
        boolean stopBehaviorFromArgs = false;
        for (String argument : args) {
            LOG.info(new ObjectMessage(Map.of("Message", "checking arg " + argument)));

            String[] values = argument.split("=");
            if (values[0].equalsIgnoreCase("-tp")) {
                testPlans = values[1];
                if (!AgentUtil.validateTestPlans(testPlans)) {
                    usage();
                    return;
                }
            } else if (values[0].equalsIgnoreCase("-ramp")) {
                agentRunData.setRampTimeMillis(Long.parseLong(values[1]) * 60000);
            } else if (values[0].equalsIgnoreCase("-client")) {
                tankHttpClientClass = StringUtils.trim(values[1]);
            } else if (values[0].equalsIgnoreCase("-d")) {
                setDebugLogger(new DebugFlowController());
            } else if (values[0].equalsIgnoreCase("-t")) {
                setDebugLogger(new TraceFlowController());
            } else if (values[0].equalsIgnoreCase("-local")) {
                isLocal = true;
            } else if (values[0].equalsIgnoreCase("-instanceId")) {
                instanceId = values[1];
            } else if (values[0].equalsIgnoreCase("-logging")) {
                agentRunData.setActiveProfile(LoggingProfile.fromString(values[1]));
            } else if (values[0].equalsIgnoreCase("-users")) {
                agentRunData.setNumUsers(Integer.parseInt(values[1]));
            } else if (values[0].equalsIgnoreCase("-capacity")) {
                capacity = Integer.parseInt(values[1]);
            } else if (values[0].equalsIgnoreCase("-start")) {
                agentRunData.setNumStartUsers(Integer.parseInt(values[1]));
            } else if (values[0].equalsIgnoreCase("-jobId")) {
                agentRunData.setJobId(values[1]);
                jobFromArgs = true;
            } else if (values[0].equalsIgnoreCase("-stopBehavior")) {
                agentRunData.setStopBehavior(StopBehavior.fromString(values[1]));
                stopBehaviorFromArgs = true;
            } else if (values[0].equalsIgnoreCase("-http")) {
                controllerBase = (values.length > 1 ? values[1] : null);
            } else if (values[0].equalsIgnoreCase("-token")) {
                token = (values.length > 1 ? values[1] : null);
            } else if (values[0].equalsIgnoreCase("-time")) {
                agentRunData.setSimulationTimeMillis(Integer.parseInt(values[1]) * 60000);
            }
        }
        if (instanceId == null) {
            try {
                instanceId = AmazonUtil.getInstanceId();
                if (StringUtils.isEmpty(instanceId)) {
                    instanceId = getLocalInstanceId();
                }
            } catch (Exception e) {
                instanceId = getLocalInstanceId();
            }
        }
        if (agentRunData.getActiveProfile() == null && !isLocal) {
            agentRunData.setActiveProfile(AmazonUtil.getLoggingProfile());
        }
        agentRunData.setMachineName(instanceId);
        agentRunData.setInstanceId(instanceId);

        if (controllerBase != null) {
            resultsReporter = ReportingFactory.getResultsReporter();
            startHttp(controllerBase, token, jobFromArgs, stopBehaviorFromArgs);
        } else {
            resultsReporter = new DummyResultsReporter();
            TestPlanSingleton.getInstance().setTestPlans(testPlans);
            runConcurrentTestPlans();
        }
    }

    private String getLocalInstanceId() {
        isLocal = true;
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException ignored) {}
        return "local-instance";
    }

    private boolean isCommandWsEnabled() {
        try {
            String value = AmazonUtil.getUserDataAsMap().get(TankConstants.KEY_COMMAND_WS_ENABLED);
            if (StringUtils.isNotBlank(value)) {
                return Boolean.parseBoolean(value);
            }
        } catch (Exception ignored) {
        }
        return tankConfig.getAgentConfig().isCommandWsEnabled();
    }

    /**
     * Display usage error text
     */
    private static void usage() {
        System.out.println("API Test Harness Usage:");
        System.out.println("java -jar apiharness-1.0-all.jar -tp=<test plan file>");
        System.out.println("-tp=<file name>:  The test plan file to execute");
        System.out.println("-ramp=<time>:  The time (min) to get to the ideal concurrent users specified");
        System.out.println("-time=<time>:  The time (min) of the simulation");
        System.out.println("-users=<# of total users>:  The number of total users to run concurrently");
        System.out.println("-start=<# of users to start with>:  The number of users to run concurrently when test begins");
        System.out.println("-http=<controller_base_url>:  The url of the controller to get test info from");
        System.out.println("-token=<agent_token>:  The tank agent token assigned by the controller");
        System.out.println("-jobId=<job_id>: The jobId of the controller to get test info from");
        System.out.println("-d:  Turns debug on to step through each request");
        System.out.println("-t:  Turns trace on to print each request");
    }

    /**
     * @param jobFromArgs true when -jobId was given; a standalone agent passes it, an EC2 agent reads it from user data
     * @param stopBehaviorFromArgs true when -stopBehavior was given
     */
    private void startHttp(String baseUrl, String token, boolean jobFromArgs, boolean stopBehaviorFromArgs) {
        isLocal = false;
        boolean wsEnabled = isCommandWsEnabled();
        baseUrl = (baseUrl == null) ? AmazonUtil.getControllerBaseUrl() : baseUrl;
        token = (token == null) ? AmazonUtil.getAgentToken() : token;
        if (capacity < 0) {
            capacity = AmazonUtil.getCapacity();
        }
        if (!jobFromArgs) {
            agentRunData.setJobId(AmazonUtil.getJobId());
        }
        if (agentRunData.getJobId() == null || "unknown".equals(agentRunData.getJobId()) || agentRunData.getJobId().isBlank()) {
            LOG.error("Missing jobId in userdata — cannot start WS agent. Exiting.");
            System.exit(1);
        }
        if (!stopBehaviorFromArgs) {
            agentRunData.setStopBehavior(AmazonUtil.getStopBehavior());
        }
        LogUtil.getLogEvent().setJobId(agentRunData.getJobId());
        if (wsEnabled) {
            try {
                int wsPort = tankConfig.getAgentConfig().getAgentPort();
                LOG.info(new ObjectMessage(Map.of("Message", "Starting controller-initiated WS server on port " + wsPort)));
                AgentCommandWebSocketServer wsServer = new AgentCommandWebSocketServer(
                        wsPort,
                        instanceId,
                        agentRunData.getJobId(),
                        capacity,
                        token);
                commandWebSocketServer = wsServer;
                wsServer.start();

                long transferTimeoutMs = Math.max(60_000L, tankConfig.getAgentConfig().getMaxAgentWaitTime());
                if (!wsServer.awaitInitialTransfer(transferTimeoutMs)) {
                    throw new RuntimeException("Timed out waiting for controller-initiated WS job config/file transfer");
                }

                AgentTestStartData startData = wsServer.getReceivedJobConfig();
                if (startData == null) {
                    throw new RuntimeException("Missing WS job_config payload");
                }

                tankConfig = new TankConfig();
                applyStartData(startData);
                ThreadContext.put("workloadType", agentRunData.getIncrementStrategy().getDisplay());
                loadScriptFromLocalFile(SCRIPT_FILE);
                wsServer.markInitialBootstrapReady();

                Thread thread = new Thread(new StartedChecker());
                thread.setName("StartedChecker");
                thread.setDaemon(false);
                thread.start();
                return;
            } catch (Exception e) {
                LOG.error("Error in WS file transfer startup path: " + e, e);
                if (commandWebSocketServer != null) {
                    commandWebSocketServer.closeServer();
                    commandWebSocketServer = null;
                }
                System.exit(0);
            }
        }

        CommandListener.startHttpServer(tankConfig.getAgentConfig().getAgentPort(), token);
        HostInfo hostInfo = new HostInfo();
        String instanceUrl = null;
        int retryCount = 0;
        while (instanceUrl == null) {
            try {
                instanceUrl = "http://" + AmazonUtil.getPublicHostName() + ":"
                        + tankConfig.getAgentConfig().getAgentPort();
            } catch (IOException e) {
                if (retryCount < FIBONACCI.length) {
                    try {
                        Thread.sleep(FIBONACCI[retryCount++] * 100);
                    } catch ( InterruptedException ie) { /*Ignore*/ }
                } else {
                    LOG.error("Error getting amazon host. maybe local.");
                    String publicIp = hostInfo.getPublicIp();

                    if (!publicIp.equals(HostInfo.UNKNOWN)) {
                        instanceUrl = "http://" + publicIp + ":"
                                + tankConfig.getAgentConfig().getAgentPort();
                        LOG.info(LogUtil.getLogMessage("MyInstanceURL from hostinfo  = " + instanceUrl));
                    } else {
                        instanceUrl = "http://localhost:" + tankConfig.getAgentConfig().getAgentPort();
                    }
                }
            }
        }
        LOG.info(new ObjectMessage(Map.of("Message", "MyInstanceURL = " + instanceUrl)));
        AgentData data = new AgentData(agentRunData.getJobId(), instanceId, instanceUrl, capacity,
                AmazonUtil.getVMRegion(), AmazonUtil.getZone());
        try {
            AgentTestStartData startData = null;
            int count = 0;
            LOG.info(LogUtil.getLogMessage("Sending AgentData to controller: " + data.toString()));
            String json = JSON_MAPPER.writeValueAsString(data);
            while (count < FIBONACCI.length) {
                try {
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(new URI(baseUrl + "/v2/agent/ready"))
                            .header(HttpHeaders.ACCEPT, ContentType.APPLICATION_JSON.getMimeType())
                            .header(HttpHeaders.CONTENT_TYPE, ContentType.APPLICATION_JSON.getMimeType())
                            .header(HttpHeaders.AUTHORIZATION, "bearer "+token)
                            .POST(BodyPublishers.ofString(json))
                            .build();
                    HttpResponse<String> response = client.send(request, BodyHandlers.ofString());
                    startData = JSON_MAPPER.readValue(response.body(), AgentTestStartData.class);
                    break;
                } catch (Exception e) {
                    LOG.error("Error sending ready: {}", e, e);
                    try {
                        Thread.sleep(FIBONACCI[count++] * 1000);
                    } catch ( InterruptedException ignored) {}
                }
            }
            writeXmlToFile(startData.getScriptUrl(), token);
            scriptUrl = startData.getScriptUrl();
            controllerToken = token;
            applyStartData(startData);

            ThreadContext.put("workloadType", agentRunData.getIncrementStrategy().getDisplay());


            if (startData.getDataFiles() != null) {
                for (DataFileRequest dfRequest : startData.getDataFiles()) {
                    saveDataFile(dfRequest, token);
                }
            }

            Thread thread = new Thread(new StartedChecker());
            thread.setName("StartedChecker");
            thread.setDaemon(false);
            thread.start();
        } catch (Exception e) {
            LOG.error("Error communicating with controller: {}", e, e);
            System.exit(0);
        }
    }

    private void applyStartData(AgentTestStartData startData) {
        agentRunData.setNumUsers(startData.getConcurrentUsers());
        agentRunData.setNumStartUsers(startData.getStartUsers());
        agentRunData.setRampTimeMillis(startData.getRampTime());
        agentRunData.setJobId(startData.getJobId());
        agentRunData.setIncrementStrategy(startData.getIncrementStrategy());
        agentRunData.setUserInterval(startData.getUserIntervalIncrement());
        agentRunData.setSimulationTimeMillis(startData.getSimulationTime());
        agentRunData.setAgentInstanceNum(startData.getAgentInstanceNum());
        agentRunData.setTotalAgents(startData.getTotalAgents());
        agentRunData.setTargetRampRate(startData.getTargetRampRate());
    }

    private void loadScriptFromLocalFile(String path) {
        try {
            File script = new File(path);
            if (!script.exists()) {
                throw new IOException("Script file not found: " + path);
            }
            String scriptXML = FileUtils.readFileToString(script, "UTF-8");
            TestPlanSingleton.getInstance().setTestPlanXML(scriptXML);
        } catch (Exception e) {
            throw new RuntimeException("Unable to load local script " + path, e);
        }
    }

    /**
     * Download the script url to file "script.xml" and pass the contents to the TestPlanSingleton
     * @param scriptUrl as incoming script location
     * 
     */
    public void writeXmlToFile(String scriptUrl, String token) {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(scriptUrl))
                .headers("Accept-Encoding", "gzip", "Authorization", "bearer "+token).build();
        File script = new File(SCRIPT_FILE);
        int retryCount = 0;
        while (true) {
            try {
                HttpResponse<InputStream> response = client.send(request, BodyHandlers.ofInputStream());
                try ( InputStream stream =
                            ("gzip".equals(response.headers().firstValue("Content-Encoding").orElse("")))
                                    ? new GZIPInputStream(response.body())
                                    : response.body()) {
                    LOG.info(LogUtil.getLogMessage("Downloading file from url " + scriptUrl + " to file " + script.getAbsolutePath()));
                    FileUtils.copyInputStreamToFile(stream, script);
                }
                String scriptXML = FileUtils.readFileToString(script, "UTF-8");
                TestPlanSingleton.getInstance().setTestPlanXML(scriptXML);
                break;
            } catch (IOException e) {
                LOG.warn(LogUtil.getLogMessage("Failed to download script file because of: " + e.toString()
                        + ". Will try "
                        + (FIBONACCI.length - retryCount) + " more times.", LogEventType.System));
                if (retryCount < FIBONACCI.length) {
                    try {
                        Thread.sleep(FIBONACCI[retryCount++] * 1000);
                    } catch ( InterruptedException ignored) {}
                } else {
                    LOG.error(LogUtil.getLogMessage("Error writing script file: " + e, LogEventType.IO), e);
                    throw new RuntimeException(e);
                }
            } catch (InterruptedException ignored) {}
        }
    }

    /**
     * Fetches the job's script again and makes it the one new users run. Users that are already running finish on the
     * script they started with.
     *
     * @throws IllegalStateException
     *             if the agent is not running a test, or has no controller to fetch the script from
     * @throws IllegalArgumentException
     *             if the new script's test plans do not line up with the running ones
     */
    public void reloadScript() {
        if (!started || cmd == AgentCommand.stop || cmd == AgentCommand.kill) {
            throw new IllegalStateException("The agent is not running a test");
        }
        File script = new File(SCRIPT_FILE);
        String url = scriptUrl;
        try {
            if (commandWebSocketServer != null) {
                // the controller pushed the new file over the WebSocket before sending the command
                TestPlanSingleton.getInstance().reloadTestPlanXML(FileUtils.readFileToString(script, "UTF-8"));
            } else if (url != null) {
                String scriptXML = downloadScript(url, controllerToken);
                TestPlanSingleton.getInstance().reloadTestPlanXML(scriptXML);
                // keep the copy on disk in step, replacing it in one move
                File part = new File(script.getAbsolutePath() + ".part");
                FileUtils.writeStringToFile(part, scriptXML, "UTF-8");
                Files.move(part.toPath(), script.getAbsoluteFile().toPath(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                throw new IllegalStateException("The agent did not get its script from a controller");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not fetch the new script: " + e.getMessage(), e);
        }
        LOG.info(LogUtil.getLogMessage("Script reloaded; users started from now on run the new version"));
    }

    private String downloadScript(String url, String token) throws IOException {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
                .timeout(RELOAD_DOWNLOAD_TIMEOUT)
                .headers("Accept-Encoding", "gzip", "Authorization", "bearer " + token).build();
        try {
            HttpResponse<InputStream> response = client.send(request, BodyHandlers.ofInputStream());
            try (InputStream stream =
                         ("gzip".equals(response.headers().firstValue("Content-Encoding").orElse("")))
                                 ? new GZIPInputStream(response.body())
                                 : response.body()) {
                if (response.statusCode() != 200) {
                    throw new IOException("the controller answered " + response.statusCode() + " for " + url);
                }
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while downloading " + url, e);
        }
    }

    private void saveDataFile(DataFileRequest dataFileRequest, String token) {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(dataFileRequest.getFileUrl()))
                .headers("Accept-Encoding", "gzip", "Authorization", "bearer "+token).build();
        String dataFileDirPath = new TankConfig().getAgentConfig().getAgentDataFileStorageDir();
        File dataFileDir = new File(dataFileDirPath);
        if (!dataFileDir.exists()) {
            if (!dataFileDir.mkdirs()) {
                throw new RuntimeException("Cannot create data file dir " + dataFileDirPath);
            }
        }
        File dataFile = new File(dataFileDir, dataFileRequest.getFileName());
        int retryCount = 0;
        while (true) {
            try {
                HttpResponse<InputStream> response = client.send(request, BodyHandlers.ofInputStream());
                try ( InputStream stream =
                              ("gzip".equals(response.headers().firstValue("Content-Encoding").orElse("")))
                                      ? new GZIPInputStream(response.body())
                                      : response.body()) {
                    LOG.info(new ObjectMessage(Map.of("Message",
                            "writing file " + dataFileRequest.getFileName() + " to " + dataFile.getAbsolutePath()
                                    + " from url " + dataFileRequest.getFileUrl())));
                    FileUtils.copyInputStreamToFile(stream, dataFile);
                }
                if (dataFileRequest.isDefaultDataFile()
                        && !dataFileRequest.getFileName().equals(TankConstants.DEFAULT_CSV_FILE_NAME)) {
                    LOG.info(new ObjectMessage(Map.of("Message", "APITestHarness - default file set to " + TankConstants.DEFAULT_CSV_FILE_NAME)));
                    File defaultFile = new File(dataFileDir, TankConstants.DEFAULT_CSV_FILE_NAME);
                    LOG.info(new ObjectMessage(Map.of("Message", "Copying default  file " + dataFile.getAbsolutePath() + " to "
                            + defaultFile.getAbsolutePath())));

                    FileUtils.copyFile(dataFile, defaultFile);
                }
                break;
            } catch (Exception e) {
                LOG.warn(new ObjectMessage(Map.of("Message", "Failed to download CSV file because of: " + e.toString()
                        + ". Will try "
                        + (FIBONACCI.length - retryCount) + " more times.")));
                if (retryCount < FIBONACCI.length) {
                    try {
                        Thread.sleep(FIBONACCI[retryCount++] * 1000);
                    } catch ( InterruptedException ie) { /*Ignore*/ }
                } else {
                    LOG.error(LogUtil.getLogMessage("Error downloading csv file: " + e, LogEventType.IO), e);
                    throw new RuntimeException(e);
                }
            }
        }

    }

    /**
     * 
     */
    public synchronized void addKill() {
        validationFailures.addKill();
    }

    /**
     * 
     */
    public synchronized void addAbort() {
        validationFailures.addAbort();
    }

    /**
     * 
     */
    public synchronized void addGoto() {
        validationFailures.addGoto();
    }

    /**
     *
     */
    public synchronized void addSkip() {
        validationFailures.addSkip();
    }

    /**
     *
     */
    public synchronized void addSkipGroup() {
        validationFailures.addSkipGroup();
    }

    /**
     *
     */
    public synchronized void addRestart() {
        validationFailures.addRestart();
    }

    public UserTracker getUserTracker() {
        return userTracker;
    }

    /**
     * Run concurrent test plans at the same time
     * 
     */
    public void runConcurrentTestPlans() {
        if (started) {
            LOG.warn(LogUtil.getLogMessage("Agent already started. Ignoring start command"));
            return;
        }
        tpsMonitor = new TPSMonitor(tankConfig.getAgentConfig().getTPSPeriod());
        String info = " RAMP_TIME=" + agentRunData.getRampTimeMillis() +
                "; agentRunData.getNumUsers()=" + agentRunData.getNumUsers() +
                "; NUM_START_THREADS=" + agentRunData.getNumStartUsers() +
                "; simulationTime=" + agentRunData.getSimulationTimeMillis();
        LOG.info(LogUtil.getLogMessage("starting test with " + info));
        started = true;

        if (agentRunData.getJobId() == null) {
            String jobId = AmazonUtil.getJobId();
            agentRunData.setJobId(jobId);
        }

        Thread monitorThread = null;
        if(agentRunData.getIncrementStrategy().equals(IncrementStrategy.increasing)) {
            doneSignal = new CountDownLatch(agentRunData.getNumUsers());
        } else {
            semaphore = new Semaphore(0); // non-linear: number of threads is unknown, so use a semaphore
        }
        try {
            HDWorkload hdWorkload = TestPlanSingleton.getInstance().getTestPlans().get(0);
            if (StringUtils.isBlank(tankHttpClientClass)) {
                tankHttpClientClass = hdWorkload.getTankHttpClientClass();
            }
            if (REMOVED_HTTPCLIENT3_CLASS.equals(tankHttpClientClass)) {
                LOG.warn(LogUtil.getLogMessage(REMOVED_HTTPCLIENT3_CLASS + " is no longer available, using " + HTTPCLIENT5_CLASS));
                tankHttpClientClass = HTTPCLIENT5_CLASS;
            }
            agentRunData.setProjectName(hdWorkload.getName());
            agentRunData.setTankhttpClientClass(tankHttpClientClass);
            Object httpClient = ((TankHttpClient) Class.forName(tankHttpClientClass).getDeclaredConstructor().newInstance()).createHttpClient();
            List<TestPlanStarter> testPlans = new ArrayList<TestPlanStarter>();
            for (HDTestPlan plan : hdWorkload.getPlans()) {
                if (plan.getUserPercentage() > 0) {
                    plan.setVariables(hdWorkload.getVariables());
                    String threadGroupName = "Test Plan Runner Group: " + plan.getTestPlanName();
                    // each new user asks for the plan again, so a reloaded script reaches users started after it
                    int planIndex = hdWorkload.getPlans().indexOf(plan);
                    TestPlanStarter starter = new TestPlanStarter(httpClient, plan,
                            () -> TestPlanSingleton.getInstance().getPlan(planIndex, plan),
                            agentRunData.getNumUsers(), tankHttpClientClass, threadGroupName, agentRunData);
                    testPlans.add(starter);
                    LOG.info(LogUtil.getLogMessage("Users for Test Plan " + plan.getTestPlanName() + " at "
                            + plan.getUserPercentage()
                            + "% = " + starter.getNumThreads()));
                    if(agentRunData.getIncrementStrategy().equals(IncrementStrategy.increasing)){
                        LOG.info(new ObjectMessage(Map.of("Message", "Users for Test Plan " + plan.getTestPlanName() + " at "
                                + plan.getUserPercentage()
                                + "% = " + starter.getNumThreads())));
                    } else {
                        LOG.info(new ObjectMessage(Map.of("Message", "Test Plan " + plan.getTestPlanName() + " at "
                                + plan.getUserPercentage()
                                + "% running nonlinear workload at "
                                + agentRunData.getTargetRampRate() * agentRunData.getTotalAgents() + " users/sec")));
                    }
                }
            }

            LOG.info(LogUtil.getLogMessage("Have all testPlan runners configured"));
            // start status thread first only
            if (!isDebug()) {
                LOG.info(LogUtil.getLogMessage("Starting monitor thread..."));
                CloudVmStatus status = getInitialStatus();
                monitorThread = new Thread(new APIMonitor(isLocal, status));
                monitorThread.setDaemon(true);
                monitorThread.setPriority(Thread.NORM_PRIORITY - 2);
                monitorThread.start();
            }

            LOG.info(LogUtil.getLogMessage("Starting threads..."));
            // start initial users
            startTime = System.currentTimeMillis();
            DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
            LOG.info(LogUtil.getLogMessage("Simulation start: " + df.format(new Date(getStartTime()))));
            if (agentRunData.getSimulationTimeMillis() != 0) {
                LOG.info(LogUtil.getLogMessage("Scheduled Simulation End : "
                        + df.format(new Date(getSimulationEndTimeMillis()))));
                LOG.info(LogUtil.getLogMessage("Max Simulation End : "
                        + df.format(new Date(getMaxSimulationEndTimeMillis()))));
            } else {
                LOG.info(LogUtil.getLogMessage("Ends at script loops completed with no Max Simulation Time."));
            }
            currentNumThreads = 0;
            if (agentRunData.getNumUsers() > 0 || agentRunData.getIncrementStrategy().equals(IncrementStrategy.standard)) {
                for (TestPlanStarter starter : testPlans) {
                    if (isDebug()) {
                        starter.run();
                    } else {
                        Thread t = new Thread(starter);
                        t.setDaemon(true);
                        t.start();
                    }
                }
                while (!testPlans.stream().allMatch(TestPlanStarter::isDone)) {
                    Thread.sleep(5000);
                }

                if(agentRunData.getIncrementStrategy().equals(IncrementStrategy.increasing)) {
                    // if we broke early, fix our countdown latch
                    int numToCount = testPlans.stream().mapToInt(TestPlanStarter::getThreadsStarted).sum();
                    while (numToCount < agentRunData.getNumUsers()) {
                        doneSignal.countDown();
                        numToCount++;
                    }
                    // wait for them to finish
                    LOG.info(new ObjectMessage(Map.of("Message", "Linear - Ramp Complete...")));

                    doneSignal.await();
                } else {
                    LOG.info(new ObjectMessage(Map.of("Message", "Nonlinear - Ramp Complete...")));
                    semaphore.acquire(currentNumThreads);
                }
            }
        } catch (InterruptedException e) {
            LOG.info(LogUtil.getLogMessage("Stopped"));
        } catch (Throwable t) {
            LOG.error(LogUtil.getLogMessage("error executing..." + t),t);
        } finally {
            LOG.info(LogUtil.getLogMessage("Test Complete..."));
            if (!isDebug()) {
                if (null != monitorThread) {
                    APIMonitor.setJobStatus(JobStatus.Completed);
                    APIMonitor.setDoMonitor(false);
                }
                sendBatchToDB(false);
            }
        }
        flowControllerTemplate.endTest();
    }

    public TPSMonitor getTPSMonitor() {
        return tpsMonitor;
    }

    /**
     * @return
     * @throws IOException
     */
    public CloudVmStatus getInitialStatus() {
        CloudVmStatus status = null;
        try {
            VMRegion region = VMRegion.STANDALONE;
            String secGroups = "unknown";
            String zone = null;
            // one zone lookup tells whether we're in Amazon and gives the region; a failure means we're not
            try {
                zone = AmazonUtil.getMetaData(CloudMetaDataType.zone);
                region = VMRegion.getRegionFromZone(zone);
            } catch (IOException e) {
                LOG.info(LogUtil.getLogMessage("Not running in Amazon; reporting as standalone."));
            }
            if (zone != null) {
                try {
                    // one group per line; the first is the one reported
                    secGroups = AmazonUtil.getMetaData(CloudMetaDataType.security_groups).lines().findFirst()
                            .orElse(secGroups);
                } catch (IOException e) {
                    LOG.warn(LogUtil.getLogMessage("Cannot read security groups: " + e.getMessage()));
                }
            }
            status = new CloudVmStatus(instanceId, agentRunData.getJobId(), secGroups, JobStatus.Unknown,
                    VMImageType.AGENT, region, zone, VMStatus.running,
                    new ValidationStatus(), 0, 0, new Date(), null);
        } catch (Exception e) {
            LOG.error(LogUtil.getLogMessage("Error creating initial status."));
            status = new CloudVmStatus(instanceId, "unknown", "wats-dev", JobStatus.Unknown,
                    VMImageType.AGENT, VMRegion.US_EAST, null, VMStatus.running,
                    new ValidationStatus(), 0, 0, new Date(), null);
        }
        status.setUserDetails(userTracker.getSnapshot());
        return status;
    }

    public synchronized void threadComplete() {
        currentUsers--;
        if(agentRunData.getIncrementStrategy().equals(IncrementStrategy.increasing)) {
            doneSignal.countDown();
            long count = doneSignal.getCount();
            // numCompletedThreads = (int) (agentRunData.getNumUsers() - count);
            if (isDebug() || count < 10) {
                LOG.info(new ObjectMessage(Map.of("Message", "User thread finished... Remaining = " + currentUsers)));
            }
        } else {
            semaphore.release();
            if (isDebug() || semaphore.availablePermits() < 10) {
                LOG.info(new ObjectMessage(Map.of("Message", "User thread finished... Remaining = " + currentUsers)));
            }
        }
    }

    public WatsAgentStatusResponse getStatus() {
        int ramp = (agentRunData.getNumUsers() - agentRunData.getNumStartUsers());

        if (ramp > 0) {
            ramp = (int) (agentRunData.getRampTimeMillis() - (agentRunData.getRampTimeMillis() * currentNumThreads) /
                    (agentRunData.getNumUsers() - agentRunData.getNumStartUsers()));
        }
        return new WatsAgentStatusResponse(System.currentTimeMillis() - startTime,
                validationFailures.getValidationKills(),
                validationFailures.getValidationAborts(),
                validationFailures.getValidationGotos(),
                validationFailures.getValidationSkips(),
                validationFailures.getValidationSkipGroups(),
                validationFailures.getValidationRestarts(),
                currentUsers, agentRunData.getNumUsers(), ramp);
    }

    public synchronized void threadStarted(Thread thread) {
        sessionThreads.add(thread);
        currentNumThreads++;
        currentUsers++;
    }

    public boolean isDebug() {
        return DEBUG;
    }

    /**
     * @return the instanceId
     */
    public String getInstanceId() {
        return instanceId;
    }

    public long getSimulationEndTimeMillis() {
        return getStartTime() + agentRunData.getSimulationTimeMillis();
    }

    public boolean hasMetSimulationTime() {
        if (!simulationTimeMet && agentRunData.getSimulationTimeMillis() > 0) {
            if (System.currentTimeMillis() > getSimulationEndTimeMillis()) {
                if (!loggedSimTime) {
                    LOG.info(new ObjectMessage(Map.of("Message", "Simulation time met")));
                    loggedSimTime = true;
                }
                simulationTimeMet = true;
                return true;
            }
        }
        return simulationTimeMet;
    }

    public void checkSimulationTime() {
        if (!simulationTimeMet) {
            hasMetSimulationTime();
        }
    }

    public long getStartTime() {
        return startTime;
    }

    public long getMaxSimulationEndTimeMillis() {
        return getSimulationEndTimeMillis() + tankConfig.getAgentConfig().getOverSimulationMaxTime();
    }

    /**
     * check the agent threads if simulation time has been met.
     */
    public void checkAgentThreads() {
        long activeCount = sessionThreads.stream().filter(Thread::isAlive).count();
        LOG.info(LogUtil.getLogMessage("Have " + activeCount + " active user Threads"));
        if (hasMetSimulationTime()) {          // && doneSignal.getCount() != 0) {
            if(agentRunData.getIncrementStrategy().equals(IncrementStrategy.increasing)) {
                LOG.info(LogUtil.getLogMessage("Linear - Max simulation time has been met and there are "
                        + doneSignal.getCount() + " threads not reporting done, interrupting remaining threads."));
                for (Thread t : sessionThreads) {
                    if (t.isAlive()) {
                        LOG.warn(LogUtil.getLogMessage("thread " + t.getName() + '-' + t.threadId()
                                + " is still running with a State of " + t.getState().name(), LogEventType.System));
                        t.interrupt();
                        doneSignal.countDown();
                    }
                }
            }
        }
        // Clean up TestPlanRunner Threads that are Thread.State.TERMINATED
        sessionThreads.removeIf(t -> t.getState().equals(Thread.State.TERMINATED));
    }

    /**
     * @param newCommand
     */
    public void setCommand(AgentCommand newCommand) {
        if (cmd != AgentCommand.stop) {
            cmd = newCommand;
            LOG.info(new ObjectMessage(Map.of("Message", "Got new Command: " + newCommand + " with " + currentNumThreads
                    + " User Threads running.")));
            APIMonitor.setJobStatus(cmd == AgentCommand.stop ? JobStatus.Stopped
                    : cmd == AgentCommand.pause ? JobStatus.Paused
                    : cmd == AgentCommand.resume_ramp || cmd == AgentCommand.run ? JobStatus.Running
                    : JobStatus.RampPaused);
            if (cmd == AgentCommand.pause) {
                for (Thread t : sessionThreads) {
                    t.interrupt();
                }
            }
        }
    }

    /**
     * @return the cmd
     */
    public AgentCommand getCmd() {
        return cmd;
    }

    public void queueTimingResult(TankResult result) {
    	if (logTiming) {
		    results.add(result);
		    // decided under one lock, so of the many user threads that find a send due, one sends
		    boolean sendDue = false;
		    synchronized (sendLock) {
		        if (send.before(new Date())) {
		            send = DateUtils.addSeconds(new Date(), interval);
		            sendDue = true;
		        }
		    }
		    if (sendDue) {
		        try {
		            sendBatchToDB(true);
		        } catch (Exception e) {
		            // a user thread calls this: reporting trouble must not fail its request
		            LOG.error(LogUtil.getLogMessage("Error sending results to the database: " + e.getMessage()), e);
		        }
		    }
    	}
    }

    private void sendBatchToDB(boolean asynch) {
        // results queued before the reporter exists wait for the next send
        if (!results.isEmpty() && logTiming && resultsReporter != null) {
            final List<TankResult> list;
            synchronized (results) {
                list = new ArrayList<TankResult>(results);
                results.clear();
            }
            resultsReporter
                    .sendTimingResults(getAgentRunData().getJobId(), getAgentRunData().getInstanceId(), list, false);
        }
    }

    public void setDebugLogger(FlowController flowController){
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Configuration config = ctx.getConfiguration();
        for (String name : new String[] { "com.intuit.tank.http", "com.intuit.tank" }) {
            // addLogger ignores a name log4j2.xml already configures, and its appender refs filter below
            // info, so replace the logger with one at DEBUG that sends to the same appenders unfiltered
            LoggerConfig current = config.getLoggerConfig(name);
            boolean configured = current.getName().equals(name);
            LoggerConfig debug = new LoggerConfig(name, Level.DEBUG, configured && current.isAdditive());
            current.getAppenders().values().forEach(appender -> debug.addAppender(appender, null, null));
            if (configured) {
                config.removeLogger(name);
            }
            config.addLogger(name, debug);
        }
        ctx.updateLoggers(config);
        DEBUG = true;
        agentRunData.setActiveProfile(LoggingProfile.VERBOSE);
        setFlowControllerTemplate(flowController);
    }

    /**
     * @return
     */
    public TankConfig getTankConfig() {
        return tankConfig;
    }

    /**
     * @return the flowControllerTemplate
     */
    public FlowController getFlowControllerTemplate() {
        return flowControllerTemplate;
    }

    /**
     * @param flowControllerTemplate
     *            the flowControllerTemplate to set
     */
    public void setFlowControllerTemplate(FlowController flowControllerTemplate) {
        this.flowControllerTemplate = flowControllerTemplate;
    }

    public int getCurrentUsers() { return currentUsers; }

    /**
     * @return the started
     */
    public boolean isStarted() {
        return started;
    }

    /**
     * @return the agentRunData
     */
    public AgentRunData getAgentRunData() {
        return agentRunData;
    }

    public void setDebug(boolean b) {
        DEBUG = b;
    }

    /**
     * @return the resultsReporter
     */
    public ResultsReporter getResultsReporter() {
        return resultsReporter;
    }

    public AgentCommandWebSocketServer getCommandWebSocketServer() {
        return commandWebSocketServer;
    }

    /**
     * @return the isLocal
     */
    public boolean isLocal() {
        return isLocal;
    }

    /**
     * @return the tankHttpClientClass
     */
    public String getTankHttpClientClass() {
        return tankHttpClientClass;
    }

    /**
     * @param tankHttpClientClass the tankHttpClientClass to set
     */
    public void setTankHttpClientClass(String tankHttpClientClass) {
        this.tankHttpClientClass = tankHttpClientClass;
    }

}
