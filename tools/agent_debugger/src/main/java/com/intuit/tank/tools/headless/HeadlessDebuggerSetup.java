/**
 *  Copyright 2015-2023 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.tools.headless;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.TestPlanSingleton;
import com.intuit.tank.harness.data.*;
import com.intuit.tank.harness.functions.JexlIOFunctions;
import com.intuit.tank.harness.functions.JexlStringFunctions;
import com.intuit.tank.logging.LoggingProfile;
import com.intuit.tank.clients.ProjectClient;
import com.intuit.tank.clients.ScriptClient;
import com.intuit.tank.projects.models.KeyPair;
import com.intuit.tank.projects.models.ProjectTO;
import com.intuit.tank.runner.TestStepContext;
import com.intuit.tank.tools.debugger.DebugStep;
import com.intuit.tank.tools.debugger.JaxbUtil;
import com.intuit.tank.tools.debugger.PanelBuilder;
import com.intuit.tank.tools.debugger.ScriptChangedListener;
import com.intuit.tank.tools.debugger.StepListener;
import com.intuit.tank.vm.api.enumerated.AgentCommand;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.xml.sax.SAXException;

import jakarta.xml.bind.JAXBException;

import javax.xml.parsers.ParserConfigurationException;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class HeadlessDebuggerSetup implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LogManager.getLogger(HeadlessDebuggerSetup.class);
    private HDWorkload currentWorkload;
    private HDTestPlan currentTestPlan;
    private final Map<String, String> projectVariables = new HashMap<String, String>();
    private final List<DebugStep> steps = new ArrayList<DebugStep>();
    private final List<StepListener> stepChangedListeners = new ArrayList<StepListener>();
    private final List<ScriptChangedListener> scriptChangedListeners = new ArrayList<ScriptChangedListener>();
    private int currentRunningStep;
    private AutomationFlowController flowController;
    private APITestHarness harness;
    private static File workingDir;
    private Thread runningThread;
    private VariablesOutput variablesOutput;
    private static final char NEWLINE = '\n';
    private ProjectClient projectClient;
    private int executedStepCounter;
    private int projectId;
    private Integer scriptId;
    private String sourceType = "project";
    private final Map<String, String> variableOverrides = new LinkedHashMap<>();
    private Integer stopAtStep;
    private boolean allowUnfiltered;
    private String username;
    private String authId;
    private String srsVersion;
    private boolean filingStatus;
    private boolean taxhubFlow;
    private boolean hostnameCheckFailed;
    private boolean ready;
    private ValidationReportData reportData;

    public HeadlessDebuggerSetup(String serviceUrl, Integer projectId, String token) {
        this(HeadlessRunOptions.forProject(serviceUrl, projectId, token));
    }

    public HeadlessDebuggerSetup(HeadlessRunOptions options) {
        String serviceUrl = StringUtils.stripEnd(options.serviceUrl(), "/");
        this.sourceType = options.sourceType();
        this.scriptId = options.scriptId();
        this.variableOverrides.putAll(options.variables());
        this.stopAtStep = options.stopAtStep();
        this.allowUnfiltered = options.allowUnfiltered();
        try {
            workingDir = PanelBuilder.createWorkingDir(serviceUrl, options.token());
            variablesOutput = new VariablesOutput(this);
            this.projectClient = new ProjectClient(serviceUrl, options.token());

            if (options.projectId() != null) {
                this.projectId = options.projectId();
                setProject(options.projectId()); // set project to step through
            } else if (options.scriptId() != null) {
                setScript(new ScriptClient(serviceUrl, options.token()), options.scriptId());
            } else {
                setScriptFile(options.scriptFile());
            }
            if(currentWorkload == null) {
                LOG.error("Error retrieving the " + sourceType + " script to replay");
                throw new RuntimeException("Error: Empty or Invalid Test Plan");
            }
            ready = !hostnameCheckFailed;
        } catch (Exception e) {
            LOG.error("Error setting up " + sourceType + ": " + e.getMessage(), e);
        }
    }

    /** Replays a saved script with no project: only the variables given on the command line are set */
    private void setScript(ScriptClient scriptClient, int scriptId) throws IOException, InterruptedException {
        String scriptXml = scriptClient.downloadHarnessScript(scriptId);
        applyVariableOverrides();
        setFromString(scriptXml);
    }

    /** Replays a harness XML file, as GET /v2/scripts/harness/download/{id} returns it */
    private void setScriptFile(java.nio.file.Path file) throws IOException {
        String scriptXml = Files.readString(file, StandardCharsets.UTF_8);
        applyVariableOverrides();
        setFromString(scriptXml);
    }

    private void applyVariableOverrides() {
        projectVariables.putAll(variableOverrides);
    }

    /** @return true when the run was told to stop before this 0-based step */
    public boolean isPastStopStep(int stepIndex) {
        return stopAtStep != null && stepIndex >= stopAtStep;
    }

    /** @return true when the project script was downloaded, passed the hostname check, and the debugger can run */
    public boolean isReady() {
        return ready;
    }

    public boolean isHostnameCheckFailed() {
        return hostnameCheckFailed;
    }

    public void setProject(Integer projectId) throws IOException, InterruptedException {
            try {
                ProjectTO project = projectClient.getProject(projectId);
                if (project != null) {
                    try {
                        String scriptXml = projectClient.downloadTestScriptForProject(project
                                .getId());
                        setProjectVariables(project);
                        applyVariableOverrides();
                        setFromString(scriptXml);
                    } catch (Exception e1) {
                        LOG.error("Error downloading project script: " + e1, e1);
                        throw e1;
                    }
                } else {
                    LOG.error("Error: Project Not Found");
                    throw new RuntimeException("Error: Project Not Found");
                }
            } catch (InterruptedException | IOException e1) {
                LOG.error("Error: Empty or Invalid Tank URL");
                throw e1;
            } catch (Exception e2) {
                LOG.error("Error setting project: " + e2);
                throw new RuntimeException("Error setting project: " + e2);
            }
    }

    /**
     * @return the steps
     */
    public List<DebugStep> getSteps() {
        return steps;
    }

    public void addStepChangedListener(StepListener l) {
        stepChangedListeners.add(l);
    }

    public void addScriptChangedListener(ScriptChangedListener l) {
        scriptChangedListeners.add(l);
    }


    /**
     * @return the projectVariables
     */
    public Map<String, String> getProjectVariables() {
        return projectVariables;
    }

    /**
     * @param projectVariables
     *            the projectVariables to set
     */
    public void setProjectVariables(Map<String, String> projectVariables) {
        this.projectVariables.clear();
        if (projectVariables != null) {
            this.projectVariables.putAll(projectVariables);
        }
    }

    /**
     * @return the currentWorkload
     */
    public HDWorkload getCurrentWorkload() {
        return currentWorkload;
    }

    /**
     * Logs the summary, writes the JSON report and deletes the working dir
     */
    public void quit() {
        LOG.info("Headless Agent Debugger - FINISHED EXECUTION");
        double executedPercentage = ((double) executedStepCounter / steps.size()) * 100;
        int roundedPercentage = (int) Math.round(executedPercentage);
        LOG.info("validation_summary");

        // get project and project_id
        Pattern pattern = Pattern.compile("project\\s+(.+)\\s+\\(id(\\d+)\\)");
        Matcher matcher = pattern.matcher(getCurrentWorkload().getName());

        if (matcher.find()) {
            String projectName = matcher.group(1);  // get PROJECT_NAME
            String projectId = matcher.group(2);  // get PROJECT_ID

            LOG.info("project," + projectName);
            LOG.info("project_id," + projectId);
        } else {
            LOG.info("project," + getCurrentWorkload().getName());
            LOG.info("project_id," + projectId);
        }
        if (scriptId != null) {
            LOG.info("script_id," + scriptId);
        }
        if (stopAtStep != null) {
            LOG.info("stop_at_step," + stopAtStep);
        }
        LOG.info("authid," + authId);
        LOG.info("username," + username);
        LOG.info("srsversion," + srsVersion);
        LOG.info("total_steps," + steps.size());
        LOG.info("total_executed," + executedStepCounter);
        LOG.info("execution_percentage," + roundedPercentage);
        LOG.info("taxhub_flow," + taxhubFlow);
        // only scripts that file a return have a filing status; UC2 and UC7 scripts don't
        if(!getCurrentWorkload().getName().contains("UC2") && !getCurrentWorkload().getName().contains("UC7")){
            LOG.info("filing_status," + filingStatus);
        }

        // timestamp
        ZonedDateTime now = ZonedDateTime.now();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ");
        LOG.info("timestamp," + now.format(formatter));

        // Write rich JSON report for external HTML report generation
        if (reportData != null) {
            reportData.setFinalMetadata(authId, username, srsVersion, filingStatus, taxhubFlow);
            reportData.writeToFile(new File(System.getProperty("user.dir")));
        }

        deleteWorkingDir();
    }

    /**
     * Deletes the temp working dir that holds the harness's settings.xml. quit() does this at the end of a run; a run
     * that stops before it starts (a failed hostname check, or no script from Tank) calls it directly.
     */
    public void deleteWorkingDir() {
        if (workingDir != null && workingDir.exists()) {
            try {
                FileUtils.deleteDirectory(workingDir);
            } catch (IOException e) {
                LOG.error("Error deleting directory " + workingDir.getAbsolutePath() + ": " + e, e);
            }
        }
    }

    /**
     * @param currentWorkload
     *            the currentWorkload to set
     */
    public void setCurrentWorkload(HDWorkload currentWorkload) {
        setCurrentTestPlan(null);
        this.currentWorkload = currentWorkload;
        if (currentWorkload != null) {
            if (!currentWorkload.getPlans().isEmpty()) {
                setCurrentTestPlan(currentWorkload.getPlans().get(0));
            }
        } else {
            setCurrentTestPlan(null);
        }
    }

    /**
     * @return the currentTestPlan
     */
    public HDTestPlan getCurrentTestPlan() {
        return currentTestPlan;
    }

    /**
     * @return the currentRunningStep
     */
    public int getCurrentRunningStep() {
        return currentRunningStep;
    }

    public void setCurrentStep(final int stepIndex) {
        currentRunningStep = stepIndex;
    }

    /**
     * @param currentTestPlan
     *            the currentTestPlan to set
     */
    public void setCurrentTestPlan(HDTestPlan currentTestPlan) {
        this.currentTestPlan = currentTestPlan;
        steps.clear();
        currentRunningStep = -1;
        populateDebugStepsList(currentTestPlan);
        if (!steps.isEmpty()) {
            fireStepChanged(0);
        }
        fireScriptChanged();
    }

    private void populateDebugStepsList(HDTestPlan currentTestPlan) {
        if (currentTestPlan != null) {
            for (HDScriptGroup group : currentTestPlan.getGroup()) {
                for (HDScript script : group.getGroupSteps()) {
                    for (HDScriptUseCase useCase : script.getUseCase()) {
                        for (TestStep step : useCase.getScriptSteps()) {
                            steps.add(new DebugStep(step));
                        }
                    }
                }
            }
        }
    }

    private boolean hostnameReplacementCheck() {
        LOG.info("Headless Agent Debugger - PRE-VALIDATION CHECK: HOSTNAME REPLACEMENT");
        int stepCount = steps.size();
        LOG.info("Total Script Steps: " + stepCount);

        long replacedCount = steps.stream()
                .map(step -> step.getStepRun().getInfo())
                .filter(url -> Strings.CS.contains(url, "#{"))
                .count();

        double replacementPercentage = (double) replacedCount / stepCount * 100;
        LOG.info(String.format("Steps with hostname replacement: %d (%.2f%%)", replacedCount, replacementPercentage));

        if (replacementPercentage >= 95.0) {
            LOG.info("Hostname replacement check PASSED: At least 95% of steps have been replaced.");
            return true;
        } else {
            if(stepCount < 200) {
                LOG.info("Hostname replacement check PASSED: UC7 Script -> less than 200 steps.");
                return true;
            }
            LOG.info("Hostname replacement check FAILED: Less than 95% of steps have been replaced.");
            return false;
        }
    }

    private HDWorkload buildHDWorkload() {
        HDWorkload workload = new HDWorkload();
        workload.setName(currentWorkload.getName());
        workload.setDescription(currentWorkload.getDescription());
        if (currentWorkload.getVariables() != null || !projectVariables.isEmpty()) {
            // a script downloaded on its own has no variables block; the command line's variables still apply
            boolean allowOverride = currentWorkload.getVariables() == null || currentWorkload.getVariables().isAllowOverride();
            HDTestVariables variables = new HDTestVariables(allowOverride);
            for (Entry<String, String> entry : this.projectVariables.entrySet()) {
                variables.addVariable(entry.getKey(), entry.getValue());
            }
            workload.setVariables(variables);
        }
        workload.getPlans().add(currentTestPlan);
        return workload;
    }

    public void setProjectVariables(ProjectTO project) {
        projectVariables.clear();
        for (KeyPair pair : project.getVariables()) {
            projectVariables.put(pair.getKey(), pair.getValue());
        }
    }

    void fireScriptChanged() {
        for (ScriptChangedListener l : scriptChangedListeners) {
            l.scriptChanged(currentTestPlan);
        }
    }

    void fireStepChanged(int stepIndex) {
        DebugStep step = null;
        if (stepIndex >= 0 && stepIndex < steps.size()) {
            step = steps.get(stepIndex);
        }
        for (StepListener l : stepChangedListeners) {
            l.stepChanged(step);
        }
    }

    void fireStepStarted(int stepIndex) {
        DebugStep step = null;
        if (stepIndex >= 0 && stepIndex < steps.size()) {
            step = steps.get(stepIndex);
        }
        for (StepListener l : stepChangedListeners) {
            l.stepEntered(step);
        }
    }

    void fireStepExited(int stepIndex) {
        DebugStep step = null;
        if (stepIndex >= 0 && stepIndex < steps.size()) {
            step = steps.get(stepIndex);
        }
        for (StepListener l : stepChangedListeners) {
            l.stepExited(step);
        }
    }

    public void next() {
        flowController.doNext();
    }

    public void stop() {
        try {
            if (harness != null) {
                harness.setCommand(AgentCommand.kill);
            }
            if (runningThread != null) {
                runningThread.interrupt();
            }
        } finally {
            testFinished();
            runningThread = null;
            harness = null;
        }
    }

    public Thread getRunningThread() {
        return runningThread;
    }

    public void start() {
        flowController = new AutomationFlowController(this);

        fireStepChanged(-1);
        if (!steps.isEmpty()) {
            steps.forEach(DebugStep::clear);
            setCurrentStep(-1);

            // start apiHarness and get the variables....
            try {
                createHarness();
                runningThread = new Thread(() -> harness.runConcurrentTestPlans());
                runningThread.start();
            } catch (Exception e) {
                LOG.error("Error starting test: " + e);
            }

        }

    }

    private void createHarness() {
        APITestHarness.destroyCurrentInstance();
        harness = APITestHarness.getInstance();
        harness.setFlowControllerTemplate(flowController);
        harness.setTankHttpClientClass(currentWorkload.getTankHttpClientClass());
        harness.getAgentRunData().setActiveProfile(LoggingProfile.VERBOSE);
        harness.getAgentRunData().setInstanceId("HeadlessDebuggerInstance");
        harness.getAgentRunData().setMachineName("headlessDebugger");
        harness.getAgentRunData().setNumUsers(1);
        harness.getAgentRunData().setJobId("headlessDebuggerJob");
        harness.getAgentRunData().setTotalAgents(1);
        harness.setDebug(true);

        TestPlanSingleton.getInstance().setTestPlan(buildHDWorkload());
        JexlIOFunctions.resetStatics();
        JexlStringFunctions.resetStatics();
    }

    public void setNextStep(TestStepContext context) {
        setCurrentStep(context.getTestStep().getStepIndex());
    }

    public void stepStarted(final TestStepContext context) {
        try {
            int stepIndex = context.getTestStep().getStepIndex();
            setCurrentStep(stepIndex);
            DebugStep debugStep = steps.get(currentRunningStep);
            if (debugStep != null) {
                debugStep.setEntryVariables(context.getVariables().getVariableValues());
                debugStep.setRequest(context.getRequest());
                debugStep.setResponse(context.getResponse());
            }
            fireStepChanged(stepIndex);
            fireStepStarted(stepIndex);
        } catch  (Exception e) {
            LOG.error("Error starting step: " + e.getMessage(), e);
        }
    }

    private void setAuthIdUsernameAndSRS(DebugStep debugStep) {
        final Map<String, String> entryVars = debugStep.getEntryVariables();
        this.authId = entryVars.get("authid");
        this.username = entryVars.get("username");
        this.srsVersion = entryVars.get("srsversion");
    }

    public void stepFinished(final TestStepContext context) { // important - step error checking
        boolean success_status = true;
        try {
            DebugStep debugStep = steps.get(currentRunningStep);
            if (debugStep != null) {
                debugStep.setExitVariables(context.getVariables().getVariableValues());
                debugStep.setRequest(context.getRequest());
                debugStep.setResponse(context.getResponse());
                setAuthIdUsernameAndSRS(debugStep);
            }

            try {
                StringBuilder sb = new StringBuilder();
                if(debugStep != null && debugStep.getStepRun() != null) {
                    sb.append(debugStep.getStepRun().getStepIndex()+1)
                            .append(",")
                            .append(debugStep.getMethod())
                            .append(",")
                            .append(debugStep.getStepRun().getInfo())
                            .append(",");
                }

                if (context.getResponse() != null) {
                    if ((context.getResponse().getHttpCode() >= 400 || context.getResponse().getHttpCode() == -1) || !context.getErrors().isEmpty()) { // ERROR - log all step info
                        sb.append("FAILURE"); // set error status
                        success_status = false;
                    } else {
                        sb.append("SUCCESS"); // set success status
                    }
                } else {
                    sb.append("FAILURE"); // set error status
                    success_status = false;
                }

                stepExecuted();
                LOG.info(sb);

                if(debugStep != null && debugStep.getStepRun() != null) {
                    // a step that failed before its response arrived has no body to read
                    if(Strings.CS.contains(debugStep.getStepRun().getInfo(), "filing-return") && debugStep.getResponse() != null) {
                        LOG.info("filing-return response body: {}", debugStep.getResponse().getBody());

                        try {
                            JsonMapper objectMapper = JsonMapper.builder().build();
                            String responseBody = debugStep.getResponse().getBody();
                            JsonNode rootNode = objectMapper.readTree(responseBody);
                            JsonNode filingStatusNode = rootNode.path("data").path("transmitResponse").path("TransmitStatus");
                            if (filingStatusNode.asString().equals("success")) {
                                filingStatus = true;
                            }
                        } catch (Exception e) {
                            LOG.error("Error parsing JSON response body", e);
                        }
                    }
                    if(Strings.CS.contains(debugStep.getStepRun().getInfo(), "taxhub")) {
                        taxhubFlow = true;
                    }
                }

                if(!success_status){
                    // a step can fail before it has a request (the runner threw) or a response (nothing came back)
                    LOG.info("******** REQUEST *********");
                    LOG.info(context.getRequest() != null ? context.getRequest().getLogMsg() : "no request"); // log full request
                    LOG.info(context.getResponse() != null ? context.getResponse().getLogMsg() : "no response"); // log full response
                    variablesOutput.displayVars(); // log variables
                }
                
                // Record step data for JSON report with full validation error details
                if (reportData != null && debugStep != null) {
                    reportData.recordStep(debugStep, success_status, context.getErrors());
                }
            } catch (Exception e1) {
                LOG.error("Error recording step result: " + e1.getMessage(), e1);
            }

            fireStepExited(context.getTestStep().getStepIndex());
        } catch (Exception e) {
            LOG.error("Error finishing step: " + e.getMessage(), e);
        }
    }

    public void testFinished() {
        runningThread = null;
        harness = null;
    }

    public TestStep getStep(int stepIndex) {
        return steps.get(stepIndex).getStepRun();
    }

    private void setFromString(String scriptXml) {
        if (StringUtils.isBlank(scriptXml)) {
            setCurrentWorkload(null);
            LOG.error("ERROR - No workload found");
        } else {
            HDWorkload workload = unmarshalWorkload(scriptXml);
            if (workload != null) {
                setCurrentWorkload(workload);
                if(!hostnameReplacementCheck()) { // check if prod filters applied; < 95% of hostname should be replaced to pass
                    if (allowUnfiltered) {
                        LOG.warn("WARNING - script failed hostname replacement check; running anyway (--allow-unfiltered)");
                    } else {
                        LOG.error("ERROR - script failed hostname replacement check and is not properly filtered, exiting...");
                        hostnameCheckFailed = true;
                        return;
                    }
                }
                LOG.info("\n");
                LOG.info("------------------------------------------------------");
                LOG.info("Headless Agent Debugger - VALIDATION RESULTS");
                LOG.info("workload=" + workload.getName() + NEWLINE);
                LOG.info("total_steps=" + steps.size());
                LOG.info("format:step_number,method,path,validation_status");
                LOG.info("------------------------------------------------------");
                
                // Initialize rich JSON report data collector
                reportData = new ValidationReportData(workload.getName(), projectId);
                reportData.setSource(sourceType, scriptId, stopAtStep);
            }
        }
    }

    private HDWorkload unmarshalWorkload(String xml) {
        try {
            return JaxbUtil.unmarshall(xml, HDWorkload.class);
        } catch (JAXBException | ParserConfigurationException | SAXException e) {
            LOG.error("Error unmarshalling xml: " + e.getMessage(), e);
        }
        return null;
    }

    public void stepExecuted() {
        executedStepCounter++;
    }

    /**
     * Records a skipped step (ThinkTime, SleepTime, or Logic step) to the JSON report.
     */
    public void recordSkippedStep(TestStep testStep) {
        if (reportData != null) {
            reportData.recordSkippedStep(testStep);
        }
    }

}
