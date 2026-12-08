package com.intuit.tank.common;

/*
 * #%L
 * Common
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import com.intuit.tank.project.RequestData;
import com.intuit.tank.project.Script;
import com.intuit.tank.project.ScriptStep;
import com.intuit.tank.script.ScriptConstants;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.test.TestGroups;
import com.intuit.tank.vm.settings.TankConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ScriptUtilTest {

    static Stream<Arguments> data() {
        return Stream.of(
                Arguments.of("#{ioFunctions.getCSVData()}", TankConstants.DEFAULT_CSV_FILE_NAME ),
                Arguments.of("#{ioFunctions.getCSVData(0)}", TankConstants.DEFAULT_CSV_FILE_NAME ),
                Arguments.of("#{ioFunctions.getCSVData( 1 )}", TankConstants.DEFAULT_CSV_FILE_NAME ),
                Arguments.of("#{ioFunctions.getCSVData( 1 , true)}", TankConstants.DEFAULT_CSV_FILE_NAME ),
                Arguments.of("#{ioFunctions.getCSVData('filename.csv')}", "'filename.csv'" ),
                Arguments.of("#{ioFunctions.getCSVData(\"filename.csv\", 1)}", "\"filename.csv\"" ),
                Arguments.of("#{ioFunctions.getCSVData('filename.csv', 1, true)}", "'filename.csv'" ),
                Arguments.of("#{ioFunctions.getCSVData(myVariable)}", "myVariable" ),
                Arguments.of(null, null )
        );
    }

    static Stream<Arguments> scriptType() {
        return Stream.of(
                Arguments.of(ScriptConstants.REQUEST, "Request Name", "key", "value"),
                Arguments.of(ScriptConstants.VARIABLE, "Variable Name", "key", "value" ),
                Arguments.of(ScriptConstants.AUTHENTICATION, "Authentication Name", ScriptConstants.AUTH_SCHEME, "value" ),
                Arguments.of(ScriptConstants.AUTHENTICATION, "Authentication Name", ScriptConstants.AUTH_HOST, "value" ),
                Arguments.of(ScriptConstants.AUTHENTICATION, "Authentication Name", ScriptConstants.AUTH_USER_NAME, "value" ),
                Arguments.of(ScriptConstants.THINK_TIME, "ThinkTime Name", "min", "10" ),
                Arguments.of(ScriptConstants.THINK_TIME, "ThinkTime Name", "@min", "20" ),
                Arguments.of(ScriptConstants.THINK_TIME, "ThinkTime Name", "max", "90" ),
                Arguments.of(ScriptConstants.THINK_TIME, "ThinkTime Name", "@max", "100" ),
                Arguments.of(ScriptConstants.LOGIC, "Logic Name", "key", "value" ),
                Arguments.of(ScriptConstants.COOKIE, "Cookie Name", ScriptConstants.COOKIE_NAME, "value" ),
                Arguments.of(ScriptConstants.COOKIE, "Cookie Name", ScriptConstants.COOKIE_VALUE, "value" ),
                Arguments.of(ScriptConstants.SLEEP, "Clear Name", ScriptConstants.TIME, "value" ),
                Arguments.of(ScriptConstants.CLEAR, "Clear Name", "key", "value" ),
                Arguments.of(ScriptConstants.TIMER, "Time Name", ScriptConstants.IS_START, "value" ),
                Arguments.of(ScriptConstants.TIMER, "Time Name", ScriptConstants.LOGGING_KEY, "value" )
        );
    }

    @ParameterizedTest
    @Tag(TestGroups.FUNCTIONAL)
    @MethodSource("data")
    public void testVariableExtraction(String input, String output) {
        ScriptStep step = buildVariableStep(input);
        String dataFile = ScriptUtil.getDataFileUse(step);
        assertEquals(output, dataFile);
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testVariableExtraction_noDataOrType() {
        assertNull(ScriptUtil.getDataFileUse(ScriptStep.builder().type(ScriptConstants.VARIABLE).build()));
        assertNull(ScriptUtil.getDataFileUse(ScriptStep.builder().build()));
    }

    private ScriptStep buildVariableStep(String input) {
        return ScriptStep.builder()
                .type(ScriptConstants.VARIABLE)
                .addDataElement(new RequestData("myVar", input, null))
                .build();
    }

    @ParameterizedTest
    @Tag(TestGroups.FUNCTIONAL)
    @MethodSource("scriptType")
    public void testCopyScriptStep(String scriptType, String name, String key, String value) {
        ScriptStep scriptStep = ScriptStep.builder()
                .type(scriptType)
                .name(name)
                .addDataElement(new RequestData(key, value, null))
                .build();
        assertEquals(name, ScriptUtil.copyScriptStep(scriptStep).getName());
    }

    @Test
    public void testUsedVariables() {
        ScriptStep scriptStep = ScriptStep.builder()
                .type(ScriptConstants.REQUEST)
                .name("Request Name")
                .hostname("localhost")
                .addRequestheader(new RequestData("@key", "#{value}", null))
                .addRequestCooky(new RequestData("#{key}", "@value", null))
                .build();
        Set<String> result = ScriptUtil.getUsedVariables(scriptStep);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals(2, result.size());
    }

    @ParameterizedTest
    @Tag(TestGroups.FUNCTIONAL)
    @MethodSource("scriptType")
    public void testCalculateStepDuration(String scriptType, String name, String key, String value) {
        ScriptStep scriptStep = ScriptStep.builder()
                .type(scriptType)
                .name(name)
                .addDataElement(new RequestData(key, value, null))
                .build();
        long result = ScriptUtil.calculateStepDuration(scriptStep, new HashMap<>(), new TankConfig());
        assertTrue(0 <= result && result < 100);
    }

    @Test
    public void testCopyScript() {
        List<ScriptStep> steps = new LinkedList<>();
        ScriptStep scriptStep = ScriptStep.builder()
                .type(ScriptConstants.REQUEST)
                .name("Request Name")
                .build();
        steps.add(scriptStep);
        Script script = Script.builder()
                .comments("testing...")
                .creator("tester")
                .name("Script Name")
                .productName("Tank")
                .runtime(100)
                .steps(steps)
                .build();
        Script newScript = ScriptUtil.copyScript("New Creator", "New Name", script);
        assertNotNull(newScript);
        assertEquals("New Creator", newScript.getCreator());
        assertEquals("New Name", newScript.getName());
        assertEquals("testing...", newScript.getComments());
        assertFalse(newScript.getScriptSteps().isEmpty());
        assertEquals(1, newScript.getScriptSteps().size());
    }

    private static ScriptStep thinkTime(String min, String max) {
        return ScriptStep.builder()
                .type(ScriptConstants.THINK_TIME)
                .addDataElement(new RequestData("minTime", min, null))
                .addDataElement(new RequestData("maxTime", max, null))
                .build();
    }

    @Test
    public void testCalculateStepDuration_thinkTimeUsesDeclaredVariables() {
        HashMap<String, String> variables = new HashMap<>();
        variables.put("minTime", "1s");
        variables.put("maxTime", "3s");

        long result = ScriptUtil.calculateStepDuration(thinkTime("#{minTime}", "#{maxTime}"), variables, new TankConfig());

        assertEquals(2000, result);
    }

    @Test
    public void testCalculateStepDuration_thinkTimeWithUnresolvedVariablesIsZero() {
        long result = ScriptUtil.calculateStepDuration(thinkTime("#{minTime}", "#{maxTime}"), new HashMap<>(), new TankConfig());

        assertEquals(0, result);
    }

    @Test
    public void testCalculateStepDuration_sleepWithUnresolvedVariableIsZero() {
        ScriptStep sleep = ScriptStep.builder()
                .type(ScriptConstants.SLEEP)
                .addDataElement(new RequestData(ScriptConstants.TIME, "#{sleepTime}", null))
                .build();

        assertEquals(0, ScriptUtil.calculateStepDuration(sleep, new HashMap<>(), new TankConfig()));
    }

    @Test
    public void testCalculateStepDuration_invalidLiteralIsZero() {
        assertEquals(0, ScriptUtil.calculateStepDuration(thinkTime("abc", "xyz"), new HashMap<>(), new TankConfig()));
    }

    private static ScriptStep webSocket(String action, String... extra) {
        ScriptStep step = new ScriptStep();
        step.setType(com.intuit.tank.script.ScriptConstants.WEBSOCKET);
        step.getData().add(new com.intuit.tank.project.RequestData("ws-action", action, "websocket"));
        step.getData().add(new com.intuit.tank.project.RequestData("ws-connection", "chat", "websocket"));
        for (int i = 0; i < extra.length; i += 2) {
            step.getData().add(new com.intuit.tank.project.RequestData(extra[i], extra[i + 1], "websocket"));
        }
        return step;
    }

    @Test
    public void webSocketStepsAreLabelledByActionAndConnection() {
        ScriptStep connect = webSocket("connect");
        connect.setProtocol("wss");
        connect.setHostname("chat.example.com:8443");
        connect.setSimplePath("/socket");
        ScriptUtil.updateStepLabel(connect);
        assertEquals("WebSocket connect [chat] wss://chat.example.com:8443/socket", connect.getLabel());

        ScriptStep send = webSocket("send");
        send.setPayload("{\"op\":\n  \"join\"}");
        ScriptUtil.updateStepLabel(send);
        assertEquals("WebSocket send [chat] {\"op\": \"join\"}", send.getLabel());

        ScriptStep expect = webSocket("expect", "ws-enabled", "false");
        expect.setResponse("{\"op\":\"joined\"}");
        ScriptUtil.updateStepLabel(expect);
        assertEquals("WebSocket expect [chat] {\"op\":\"joined\"} (disabled)", expect.getLabel());

        ScriptStep close = webSocket("close");
        ScriptUtil.updateStepLabel(close);
        assertEquals("WebSocket close [chat]", close.getLabel());
    }

    @Test
    public void webSocketExpectAssignmentsCountAsAssignments() {
        ScriptStep expect = webSocket("expect");
        expect.getResponseData().add(new com.intuit.tank.project.RequestData("sessionId", "=/id", "bodyAssignment"));
        assertEquals(1, ScriptUtil.getAssignments(expect).size());
    }
}
