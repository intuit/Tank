package com.intuit.tank.runner;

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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.intuit.tank.harness.StopBehavior;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.FlowController;
import com.intuit.tank.harness.data.FailableStep;
import com.intuit.tank.harness.data.HDScript;
import com.intuit.tank.harness.data.HDScriptGroup;
import com.intuit.tank.harness.data.HDScriptUseCase;
import com.intuit.tank.harness.data.HDTestPlan;
import com.intuit.tank.harness.data.HDTestVariables;
import com.intuit.tank.harness.data.HDVariable;
import com.intuit.tank.harness.data.RequestStep;
import com.intuit.tank.harness.data.WebSocketStep;
import com.intuit.tank.harness.data.TestStep;
import com.intuit.tank.harness.logging.LogEvent;
import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.harness.test.AbortScriptException;
import com.intuit.tank.harness.test.GotoScriptException;
import com.intuit.tank.harness.test.KillScriptException;
import com.intuit.tank.harness.test.NextScriptGroupException;
import com.intuit.tank.harness.test.RestartScriptException;
import com.intuit.tank.harness.test.data.Variables;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.http.TankHttpClient;
import com.intuit.tank.http.TankWebSocket;
import com.intuit.tank.runner.method.TestStepRunner;
import com.intuit.tank.runner.method.TimerMap;
import com.intuit.tank.script.ScriptConstants;
import com.intuit.tank.vm.api.enumerated.AgentCommand;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.vm.common.util.MethodTimer;
import com.intuit.tank.vm.settings.TankConfig;

public class TestPlanRunner implements Runnable {

    private static final Logger LOG = LogManager.getLogger(TestPlanRunner.class);
    private Variables variables;
    private TimerMap timerMap;
    private String uniqueName;
    private HDTestPlan testPlan;
    private int threadNumber;
    private Object httpClient;
    private TankHttpClient tankHttpClient;
    private String httpClientClass;
    private BaseRequest previousRequest = null;
    private BaseResponse previousResponse = null;
    private FlowController flowController;
    private boolean finished = false;
    private Map<String, String> headerMap;
    private final Map<String, TankWebSocket> webSockets = new HashMap<>();

    private static final class AgentHeaders {
        private static final Map<String, String> MAP = new TankConfig().getAgentConfig().getRequestHeaderMap();
    }

    public TestPlanRunner(Object httpClient, HDTestPlan testPlan, int threadNumber, String httpClientClass) {
        headerMap = AgentHeaders.MAP;
        this.testPlan = testPlan;
        this.threadNumber = threadNumber;
        this.httpClientClass = httpClientClass;
        this.httpClient = httpClient;
    }
    
    public TestPlanRunner( HDTestPlan testPlan, int threadNumber, String httpClientClass) {
        headerMap = AgentHeaders.MAP;
        this.testPlan = testPlan;
        this.threadNumber = threadNumber;
        this.httpClientClass = httpClientClass;
    }

    /**
     * @return the headerMap
     */
    public Map<String, String> getHeaderMap() {
        return headerMap;
    }

    public void setHttpClient(TankHttpClient httpClient) {
        this.tankHttpClient = httpClient;
    }

    public TankHttpClient getHttpClient() {
        return this.tankHttpClient;
    }

    /**
     * This user's open WebSocket connections by the name the script gave them. Only touched from the user's own
     * thread.
     */
    public Map<String, TankWebSocket> getWebSockets() {
        return webSockets;
    }

    /** Drops every WebSocket the user still has open, so none outlives the user or leaks into a restarted plan. */
    private void closeWebSockets() {
        webSockets.values().forEach(TankWebSocket::abort);
        webSockets.clear();
    }

    public void setUniqueName(String name) {
        this.uniqueName = name;
    }

    public void run() {
        tankHttpClient = initHttpClient();
        tankHttpClient.setHttpClient(httpClient);
        flowController = APITestHarness.getInstance().getFlowControllerTemplate().cloneController();

        MethodTimer mt = new MethodTimer(LOG, getClass(), "runTestPlan(" + testPlan.getTestPlanName() + ")");
        LogEvent logEvent = LogUtil.getLogEvent();
        variables = new Variables();
        logEvent.setVariables(variables);
        logEvent.setTestPlan(testPlan);
        timerMap = new TimerMap();
        HDTestVariables variableDefinitions = testPlan.getVariables();
        if (variableDefinitions != null) {
            for (HDVariable v : variableDefinitions.getVariables()) {
                variables.addVariable(v.getKey(), v.getValue(), variableDefinitions.isAllowOverride());
            }
        }
        variables.addVariable("THREAD_ID", Integer.toString(threadNumber), false);
        List<HDScriptGroup> group = testPlan.getGroup();
        try {
            int i = 0;

            mainLoop: while (i < group.size()) {
                HDScriptGroup hdScriptGroup = group.get(i);
                logEvent.setGroup(hdScriptGroup);
                hdScriptGroup.setParent(testPlan);

                int scriptGroupLoop = 0;
                while (scriptGroupLoop < hdScriptGroup.getLoop()) {
                    List<HDScript> groupSteps = hdScriptGroup.getGroupSteps();
                    if (APITestHarness.getInstance().getCmd() == AgentCommand.kill) {
                        return;
                    }
                    try {
                        runTestGroup(groupSteps, hdScriptGroup);
                    } catch (KillScriptException e) {
                        LOG.info(LogUtil.getLogMessage(e.getMessage()));
                        return;
                    } catch (NextScriptGroupException e) {
                        scriptGroupLoop = hdScriptGroup.getLoop();
                        break;
                    } catch (RestartScriptException e) {
                        closeWebSockets();
                        i = 0;
                        continue mainLoop;
                    }
                    if (isCompleted(StopBehavior.END_OF_SCRIPT_GROUP, finished)) {
                        LOG.info(LogUtil.getLogMessage("finished or Stop set to end of script group, exiting at group " + hdScriptGroup.getName()));
                        return;
                    }
                    scriptGroupLoop++;
                }
                if (group.get(group.size() - 1) != hdScriptGroup) {
                    i++;
                } else {
                    // All Threads should end after loops complete.
                    return;
                }
            }
        } catch (Throwable e) {
            LOG.error(LogUtil.getLogMessage("Unexpected exception in test: " + e.toString()), e);
        } finally {
            closeWebSockets();
            if (tankHttpClient != null) {
                tankHttpClient.close();
            }
            APITestHarness.getInstance().threadComplete();
            LOG.info(LogUtil.getLogMessage(mt.getNaturalTimeMessage() + " Test complete. Exiting..."));
        }
    }

    private void runTestGroup(List<HDScript> scripts, HDScriptGroup parent)
            throws KillScriptException, RestartScriptException {
        MethodTimer mt = new MethodTimer(LOG, getClass(), "runScriptGroup(" + parent.getName() + ")");
        LogEvent logEvent = LogUtil.getLogEvent();
        try {
            for (HDScript hdscript : scripts) {
                MethodTimer mt1 = new MethodTimer(LOG, getClass(), "runScript(" + hdscript.getName() + ")");
                logEvent.setScript(hdscript);
                //LOG.info(LogUtil.getLogMessage("Entering Script", LogEventType.Informational));
                hdscript.setParent(parent);
                int scriptLoop = 0;
                APITestHarness.getInstance().getUserTracker().add(hdscript.getName());
                try {
                    while (scriptLoop < hdscript.getLoop()) {
                        String gotoGroup = null;
                        List<HDScriptUseCase> useCaseList = hdscript.getUseCase();
                        for (int i = 0; i < useCaseList.size(); i++) {
                            if (APITestHarness.getInstance().getCmd() == AgentCommand.kill) {
                                return;
                            }
                            HDScriptUseCase hdScriptUseCase = useCaseList.get(i);
                            hdScriptUseCase.setParent(hdscript);
                            if (gotoGroup != null) {
                                if (!checkGotoGroupUseCase(hdScriptUseCase, gotoGroup)) {
                                    continue;
                                } else {
                                    gotoGroup = null;
                                }
                            }
                            try {
                                runScriptSteps(hdScriptUseCase);
                                // If command is stop and stop behavior is end of step, exit the loop.
                                if (shouldStop(StopBehavior.END_OF_STEP)) {
                                    return;
                                }
                            } catch (GotoScriptException e) {
                                i = -1; // the loop's i++ makes the search start at the first use case
                                gotoGroup = e.getGotoTarget();
                            }
                        }

                        scriptLoop++;
                    }
                } catch (AbortScriptException ase) {
                    // ignore and go to next script
                } finally {
                    LOG.info(LogUtil.getLogMessage(mt1.getNaturalTimeMessage()));
                    APITestHarness.getInstance().getUserTracker().remove(hdscript.getName());
                }
                // If stop command received, and stop behavior is end of script, exit here.
                if (shouldStop(StopBehavior.END_OF_SCRIPT)) {
                    LOG.info(LogUtil.getLogMessage("Stop command received. Stop set to end of script. End of script "
                            + hdscript.getName() + " reached. Exiting..."));
                    return;
                }
            }
        } finally {
            LOG.info(LogUtil.getLogMessage(mt.getNaturalTimeMessage()));
        }
    }

    /**
     * Check to see if the thread/virtual user should continue for another loop
     * 
     * @param stopBehavior
     * @param finished
     * 
     * @return
     */
    private boolean isCompleted(StopBehavior stopBehavior, boolean finished) {
        return (shouldStop(stopBehavior)
                || (finished && (APITestHarness.getInstance().getAgentRunData().getSimulationTimeMillis() <= 0
                || APITestHarness.getInstance().hasMetSimulationTime()
                || APITestHarness.getInstance().isDebug())));
    }

    private boolean shouldStop(StopBehavior stopBehavior) {
        return APITestHarness.getInstance().getCmd() == AgentCommand.stop &&
                APITestHarness.getInstance().getAgentRunData().getStopBehavior() == stopBehavior;
    }

    private boolean checkGotoGroupUseCase(HDScriptUseCase hdScriptUseCase, String gotoGroup) {
        List<TestStep> scriptSteps = hdScriptUseCase.getScriptSteps();
        return scriptSteps.stream().anyMatch(testStep -> gotoGroup.equals(scriptGroupNameOf(testStep)));
    }

    /**
     * The script group a step belongs to, for goto and skip-group matching. Only request and WebSocket steps carry
     * one for this purpose; other steps return null.
     */
    private static String scriptGroupNameOf(TestStep testStep) {
        if (testStep instanceof RequestStep) {
            return ((RequestStep) testStep).getScriptGroupName();
        }
        if (testStep instanceof WebSocketStep) {
            return ((WebSocketStep) testStep).getScriptGroupName();
        }
        return null;
    }

    private void runScriptSteps(HDScriptUseCase hdScriptUseCase) throws KillScriptException,
            AbortScriptException, GotoScriptException, RestartScriptException, NextScriptGroupException {
        List<TestStep> scriptSteps = hdScriptUseCase.getScriptSteps();
        String gotoGroup = null;
        LogEvent logEvent = LogUtil.getLogEvent();
        for (int i = 0; i < scriptSteps.size(); i++) {
            while (APITestHarness.getInstance().getCmd() == AgentCommand.pause) {
                if (APITestHarness.getInstance().hasMetSimulationTime()) {
                    APITestHarness.getInstance().setCommand(AgentCommand.stop);
                    break;
                } else {
                    try {
                        Thread.sleep(APITestHarness.POLL_INTERVAL);
                    } catch (InterruptedException e) {
                        // LOG.warn("Got interrupded during pause.");
                    }
                }
            }
            if (APITestHarness.getInstance().getCmd() == AgentCommand.kill) {
                return;
            }
            TestStep testStep = scriptSteps.get(i);
            logEvent.setStep(testStep);
            testStep.setParent(hdScriptUseCase);
            if (gotoGroup != null) {
                if (testStep instanceof RequestStep || testStep instanceof WebSocketStep) {
                    String stepGroupName = scriptGroupNameOf(testStep);
                    logEvent.setStepGroupName(stepGroupName);
                    if (!gotoGroup.equalsIgnoreCase(stepGroupName)) {
                        continue;
                    }
                }
            }

            TestStepContext tsc = new TestStepContext(testStep, variables,
                    testPlan.getTestPlanName(),
                    uniqueName, timerMap, this);
            tsc.setRequest(previousRequest);
            tsc.setResponse(previousResponse);
            if (!flowController.shouldExecute(tsc)) {
                continue;
            }
            flowController.nextStep(tsc);
            if (!flowController.shouldExecute(tsc)) {
                continue;
            }

            TestStepRunner tsr = new TestStepRunner(tsc);
            flowController.startStep(tsc);
            String validation = TankConstants.HTTP_CASE_FAIL;
            try {
                validation = tsr.execute();
            } catch (Error e) {
                if(e instanceof OutOfMemoryError){
                    throw (OutOfMemoryError) e;
                }
                throw new Error(e);
            } catch (Exception e) {
                if (e instanceof RuntimeException) {
                    throw (RuntimeException) e;
                }
                throw new RuntimeException(e);
            } finally {
                flowController.endStep(tsc);
            }
            previousRequest = tsc.getRequest();
            previousResponse = tsc.getResponse();
            if (previousResponse != null) {
                previousResponse.releaseParsedData();
            }

            if (validation.equals(TankConstants.HTTP_CASE_FAIL)) {
                FailableStep rs = (FailableStep) tsc.getTestStep();
                String onFail = rs.getOnFail();
                if (onFail.equalsIgnoreCase(TankConstants.HTTP_CASE_SKIP)) {
                    APITestHarness.getInstance().addSkip();
                    String groupNameToSkip = rs.getScriptGroupName();
                    for (int j = i + 1; j < scriptSteps.size(); j++) {
                        TestStep testStep2 = scriptSteps.get(j);
                        String scriptGroupToTest = null;
                        scriptGroupToTest = scriptGroupNameOf(testStep2);

                        if (!groupNameToSkip.equals(scriptGroupToTest)) {
                            i = j - 1; // the loop's i++ makes step j the next one run
                            break;
                        }
                        if (j == scriptSteps.size() - 1) {
                            return;
                        }
                    }
                } else if (onFail.equalsIgnoreCase(TankConstants.HTTP_CASE_KILL)) {
                    APITestHarness.getInstance().addKill();
                    throw new KillScriptException("Killing " + tsc.getTestStep());
                } else if (onFail.equalsIgnoreCase(TankConstants.HTTP_CASE_SKIPGROUP)) {
                    APITestHarness.getInstance().addSkipGroup();
                    throw new NextScriptGroupException("Skipping test group at " + tsc.getTestStep());
                } else if (onFail.equalsIgnoreCase(TankConstants.HTTP_CASE_ABORT)) {
                    APITestHarness.getInstance().addAbort();
                    throw new AbortScriptException("Aborting " + tsc.getTestStep());
                } else if (onFail.equalsIgnoreCase(TankConstants.HTTP_CASE_RESTART)) {
                    if (APITestHarness.getInstance().hasMetSimulationTime()) {
                        APITestHarness.getInstance().addKill();
                        throw new KillScriptException("Killing " + tsc.getTestStep());
                    }
                    else {
                        APITestHarness.getInstance().addRestart();
                        throw new RestartScriptException("Restarting user at " + tsc.getTestStep());
                    }
                } else if (onFail.toLowerCase().startsWith(ScriptConstants.ACTION_GOTO_PREFIX)) {
                    gotoGroup = StringUtils.substring(onFail, ScriptConstants.ACTION_GOTO_PREFIX.length());
                    i = -1;
                    APITestHarness.getInstance().addGoto();
                    throw new GotoScriptException("Go to group " + gotoGroup, gotoGroup);
                }
            }
            // If command is stop and stop behavior is end of step, exit the loop.
            if (shouldStop(StopBehavior.END_OF_STEP)) {
                LOG.info(LogUtil.getLogMessage("Stop command received. Stop set to end of step. End of step "
                        + testStep.getStepIndex() + " reached. Exiting..."));
                return;
            }
        }
    }

    public TankHttpClient initHttpClient() {
        try {
            //get the client from a factory and set it here.
            TankHttpClient tankhttpclient = (TankHttpClient) Class.forName(httpClientClass).getDeclaredConstructor().newInstance();
            Long connectionTimeout = APITestHarness.getInstance().getTankConfig().getAgentConfig().getConnectionTimeout();
            if (connectionTimeout != null) {
                tankhttpclient.setConnectionTimeout(connectionTimeout);
            }
            return tankhttpclient;
        } catch (Exception e) {
            LOG.error(LogUtil.getLogMessage("TankHttpClient specified incorrectly: " + e),e);
            throw new RuntimeException(e);
        }
    }
}
