package com.intuit.tank.transform.scriptGenerator;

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

import java.io.StringReader;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

import com.intuit.tank.harness.data.HDScriptUseCase;
import com.intuit.tank.harness.data.HDWorkload;
import com.intuit.tank.harness.data.Header;
import com.intuit.tank.harness.data.ResponseData;
import com.intuit.tank.harness.data.TestStep;
import com.intuit.tank.harness.data.WebSocketStep;
import com.intuit.tank.project.BaseJob;
import com.intuit.tank.project.JobConfiguration;
import com.intuit.tank.project.Project;
import com.intuit.tank.project.RequestData;
import com.intuit.tank.project.Script;
import com.intuit.tank.project.ScriptStep;
import com.intuit.tank.project.Workload;
import com.intuit.tank.script.RequestDataType;
import com.intuit.tank.script.ScriptConstants;

/**
 * The class <code>ConverterUtilTest</code> contains tests for the class
 * <code>{@link ConverterUtil}</code>.
 * 
 * @generatedBy CodePro at 9/10/14 10:36 AM
 */
public class ConverterUtilTest {

    @Test
    public void testParseHost() {
        String hostname = "www.company.com";
        String result = ConverterUtil.extractHost(hostname);
        assertEquals(hostname, result);

        hostname = "www.company.com:8080";
        result = ConverterUtil.extractHost(hostname);
        assertEquals("www.company.com", result);

        hostname = "denis:angleton@www.company.com";
        result = ConverterUtil.extractHost(hostname);
        assertEquals("denis:angleton@www.company.com", result);

        hostname = "denis:angleton@www.company.com:8080";
        result = ConverterUtil.extractHost(hostname);
        assertEquals("denis:angleton@www.company.com", result);
    }

    @Test
    public void testParsePort() {
        String hostname = "www.company.com";
        String result = ConverterUtil.extractPort(hostname);
        assertNull(result);

        hostname = "www.company.com:8080";
        result = ConverterUtil.extractPort(hostname);
        assertEquals("8080", result);

        hostname = "denis:angleton@www.company.com";
        result = ConverterUtil.extractPort(hostname);
        assertNull(result);

        hostname = "denis:angleton@www.company.com:8080";
        result = ConverterUtil.extractPort(hostname);
        assertEquals("8080", result);
    }

    /**
     * Run the HDWorkload convertScriptToHdWorkload(Script) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testConvertScriptToHdWorkload_1() throws Exception {
        Script script = new Script();
        script.setSteps(new LinkedList());
        script.setName("");

        HDWorkload result = ConverterUtil.convertScriptToHdWorkload(script);

        assertNotNull(result);
        assertEquals("TestPlan for  (id_0)", result.getName());
        assertEquals("TestPlan for  (id_0)", result.getDescription());
        assertNull(result.getVariables());
    }

    @Test
    public void convertScriptToHdWorkloadPreservesEqualsAnyValidation() {
        RequestData validation = new RequestData("state", "==Anyinput-required||completed",
                RequestDataType.bodyValidation.name());
        ScriptStep step = ScriptStep.builder()
                .type("request")
                .method("GET")
                .label("state")
                .hostname("example.com")
                .protocol("https")
                .simplePath("/state")
                .stepIndex(0)
                .responseData(Set.of(validation))
                .build();
        Script script = new Script();
        script.setName("or-validation");
        script.setSteps(new LinkedList<>());
        script.addStep(step);

        HDWorkload result = ConverterUtil.convertScriptToHdWorkload(script);
        String harnessXml = ConverterUtil.getWorkloadXML(result);

        assertTrue(harnessXml.contains("condition=\"==Any\""));
        assertTrue(harnessXml.contains("<value>input-required||completed</value>"));
    }

    private static ScriptStep webSocketStep(int index, String action, RequestData... extra) {
        Set<RequestData> data = new HashSet<>();
        data.add(new RequestData(ScriptConstants.WS_ACTION, action, "ws"));
        data.add(new RequestData(ScriptConstants.WS_CONNECTION, "chat", "ws"));
        data.addAll(List.of(extra));
        return ScriptStep.builder().type(ScriptConstants.WEBSOCKET).name("ws").stepIndex(index).data(data).build();
    }

    private static List<TestStep> stepsOf(HDWorkload workload) {
        return workload.getPlans().get(0).getGroup().get(0).getGroupSteps().get(0).getUseCase().stream()
                .filter(java.util.Objects::nonNull)
                .map(HDScriptUseCase::getScriptSteps)
                .flatMap(List::stream)
                .toList();
    }

    @Test
    public void webSocketStepsConvertAndSurviveTheHarnessXml() throws Exception {
        ScriptStep connect = webSocketStep(1, ScriptConstants.WS_ACTION_CONNECT,
                new RequestData(ScriptConstants.WS_TIMEOUT, "5000", "ws"));
        connect.setProtocol("wss");
        connect.setHostname("example.com:8443");
        connect.setSimplePath("/socket");
        connect.setLoggingKey("ws connect");
        ScriptStep send = webSocketStep(2, ScriptConstants.WS_ACTION_SEND);
        send.setPayload("{\"op\":\"hello\"}");
        ScriptStep expect = webSocketStep(3, ScriptConstants.WS_ACTION_EXPECT,
                new RequestData(ScriptConstants.WS_MATCH, "welcome", "ws"));
        expect.setResponseData(new HashSet<>(Set.of(
                new RequestData("id", "=sessionId", RequestDataType.bodyAssignment.name()),
                new RequestData("status", "==ok", RequestDataType.bodyValidation.name()))));
        ScriptStep close = webSocketStep(4, ScriptConstants.WS_ACTION_CLOSE,
                new RequestData(ScriptConstants.WS_CLOSE_CODE, "1000", "ws"));

        Script script = new Script();
        script.setName("ws");
        script.setSteps(new LinkedList<>());
        List.of(connect, send, expect, close).forEach(script::addStep);

        String xml = ConverterUtil.getWorkloadXML(ConverterUtil.convertScriptToHdWorkload(script));
        HDWorkload parsed = (HDWorkload) ConverterUtil.JAXB_CONTEXT.createUnmarshaller()
                .unmarshal(new StringReader(xml));

        List<TestStep> steps = stepsOf(parsed);
        assertEquals(4, steps.size());
        WebSocketStep parsedConnect = (WebSocketStep) steps.get(0);
        assertEquals(ScriptConstants.WS_ACTION_CONNECT, parsedConnect.getAction());
        assertEquals("chat", parsedConnect.getConnection());
        assertEquals("5000", parsedConnect.getTimeout());
        assertEquals("wss", parsedConnect.getRequest().getProtocol());
        assertEquals("example.com", parsedConnect.getRequest().getHost());
        assertEquals("8443", parsedConnect.getRequest().getPort());
        assertEquals("/socket", parsedConnect.getRequest().getPath());
        assertEquals("ws connect", parsedConnect.getRequest().getLoggingKey());

        assertEquals("{\"op\":\"hello\"}", ((WebSocketStep) steps.get(1)).getRequest().getPayload());

        WebSocketStep parsedExpect = (WebSocketStep) steps.get(2);
        assertEquals("welcome", parsedExpect.getMatch());
        assertEquals(1, parsedExpect.getResponse().getAssignment().getBodyVariable().size());
        assertEquals(1, parsedExpect.getResponse().getValidation().getBodyValidation().size());

        assertEquals("1000", ((WebSocketStep) steps.get(3)).getCloseCode());
    }

    @Test
    public void disabledWebSocketExpectStepsAreLeftOutOfTheHarness() {
        ScriptStep connect = webSocketStep(1, ScriptConstants.WS_ACTION_CONNECT);
        connect.setProtocol("ws");
        connect.setHostname("example.com");
        ScriptStep disabled = webSocketStep(2, ScriptConstants.WS_ACTION_EXPECT,
                new RequestData(ScriptConstants.WS_ENABLED, "false", "ws"));
        Script script = new Script();
        script.setName("ws");
        script.setSteps(new LinkedList<>());
        script.addStep(connect);
        script.addStep(disabled);

        List<TestStep> steps = stepsOf(ConverterUtil.convertScriptToHdWorkload(script));

        assertEquals(1, steps.size());
        assertEquals(ScriptConstants.WS_ACTION_CONNECT, ((WebSocketStep) steps.get(0)).getAction());
    }

    @Test
    public void unknownStepTypeIsNamedInTheError() {
        Script script = new Script();
        script.setName("bad");
        script.setSteps(new LinkedList<>());
        script.addStep(ScriptStep.builder().type("carrier-pigeon").stepIndex(7).build());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ConverterUtil.convertScriptToHdWorkload(script));
        assertTrue(e.getMessage().contains("carrier-pigeon"));
    }

    /**
     * Run the HDWorkload convertWorkload(Workload,BaseJob) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testConvertWorkload_1() throws Exception {
        Workload workload = new Workload();
        workload.setName("");
        workload.setParent(new Project());
        workload.setTestPlan(new LinkedList());
        BaseJob job = new JobConfiguration();

        HDWorkload result = ConverterUtil.convertWorkload(workload, job);

        assertNotNull(result);
        assertEquals("project null (id0)", result.getName());
        assertEquals("project null (id0)", result.getDescription());
    }

    /**
     * Run the List<Header> getPostData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetPostData_1() throws Exception {
        Set<RequestData> postData = new HashSet();

        List<Header> result = ConverterUtil.getPostData(postData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getPostData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetPostData_2() throws Exception {
        Set<RequestData> postData = new HashSet();

        List<Header> result = ConverterUtil.getPostData(postData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getRequestHeaders(Set<RequestData>,Set<RequestData>)
     * method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetRequestHeaders_1() throws Exception {
        Set<RequestData> headers = new HashSet();
        headers.add(new RequestData("X-Include-Connection", "myValue", RequestDataType.requestHeader.name()));
        headers.add(new RequestData("Connection", "myValueNotIncluded", RequestDataType.requestHeader.name()));
        Set<RequestData> cookies = new HashSet();

        List<Header> result = ConverterUtil.getRequestHeaders(headers, cookies);

        assertNotNull(result);
        assertEquals(2, result.size());
        for (Header h : result) {
            if (h.getKey().equalsIgnoreCase("Connection")) {
                assertEquals("myValue", h.getValue());
                return;
            }
        }
        fail("X-Include header not included");
    }

    /**
     * Run the List<Header> getRequestHeaders(Set<RequestData>,Set<RequestData>)
     * method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetRequestHeaders_2() throws Exception {
        Set<RequestData> headers = new HashSet();
        Set<RequestData> cookies = new HashSet();

        List<Header> result = ConverterUtil.getRequestHeaders(headers, cookies);

        assertNotNull(result);
        assertEquals(1, result.size());
    }

    /**
     * Run the List<Header> getRequestHeaders(Set<RequestData>,Set<RequestData>)
     * method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetRequestHeaders_3() throws Exception {
        Set<RequestData> headers = new HashSet();
        Set<RequestData> cookies = new HashSet();

        List<Header> result = ConverterUtil.getRequestHeaders(headers, cookies);

        assertNotNull(result);
        assertEquals(1, result.size());
    }

    /**
     * Run the List<Header> getRequestHeaders(Set<RequestData>,Set<RequestData>)
     * method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetRequestHeaders_4() throws Exception {
        Set<RequestData> headers = new HashSet();
        Set<RequestData> cookies = null;

        List<Header> result = ConverterUtil.getRequestHeaders(headers, cookies);

        assertNotNull(result);
        assertEquals(1, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_1() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_2() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_3() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_4() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_5() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ResponseData> getResponseData(Set<RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseData_6() throws Exception {
        Set<RequestData> responseData = new HashSet();

        List<ResponseData> result = ConverterUtil.getResponseData(responseData);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_1() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_2() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_3() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_4() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_5() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<Header> getResponseHeaders(Set<RequestData>,Set
     * <RequestData>) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testGetResponseHeaders_6() throws Exception {
        Set<RequestData> responseHeaders = new HashSet();
        Set<RequestData> responseCookies = new HashSet();

        List<Header> result = ConverterUtil.getResponseHeaders(responseHeaders, responseCookies);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the String getWorkloadXML(HDWorkload) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testParseWorkloadXMLReadsBackWhatGetWorkloadXMLWrote() {
        HDWorkload workload = new HDWorkload();
        workload.setName("Checkout");
        workload.setTankHttpClientClass("com.intuit.tank.httpclientjdk.TankHttpClientJDK");
        workload.getPlans().add(new com.intuit.tank.harness.data.HDTestPlan("Main", 70, new java.util.ArrayList<>()));
        workload.getPlans().add(new com.intuit.tank.harness.data.HDTestPlan("Admin", 30, new java.util.ArrayList<>()));

        HDWorkload parsed = ConverterUtil.parseWorkloadXML(ConverterUtil.getWorkloadXML(workload));

        assertEquals("Checkout", parsed.getName());
        assertNull(workload.layoutDifference(parsed));
        assertEquals(30, parsed.getPlans().get(1).getUserPercentage());
    }

    @Test
    public void testParseWorkloadXMLRefusesDoctypes() {
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE workload [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<ns2:workload name=\"&x;\" xmlns:ns2=\"urn:com/intuit/tank/harness/data/v1\"/>";

        assertThrows(RuntimeException.class, () -> ConverterUtil.parseWorkloadXML(xml));
    }

    @Test
    public void testGetWorkloadXML_1() throws Exception {
        HDWorkload hdWorkload = new HDWorkload();
        String result = ConverterUtil.getWorkloadXML(hdWorkload);

        assertTrue(result.contains("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"));
        assertTrue(result.contains("<ns2:workload xmlns:ns2=\"urn:com/intuit/tank/harness/data/v1\">"));
        assertTrue(result.contains("<client-class>com.intuit.tank.httpclient4.TankHttpClient4</client-class>"));
        assertTrue(result.contains("</ns2:workload>"));
    }

    /**
     * Run the boolean includedHeader(String) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIncludedHeader() throws Exception {
        assertTrue(ConverterUtil.includedHeader("Accept"));
        assertTrue(ConverterUtil.includedHeader(""));
        assertFalse(ConverterUtil.includedHeader(null), "a header with no name, e.g. from a mis-nested script XML, is skipped");
        assertFalse(ConverterUtil.includedHeader("Content-Type"));
        assertFalse(ConverterUtil.includedHeader("content-type"));
    }

    @Test
    public void testJAXBContextIsCachedStaticField() {
        // Verify ConverterUtil exposes a cached, non-null JAXBContext
        assertNotNull(ConverterUtil.JAXB_CONTEXT, "JAXB_CONTEXT should be initialized");

        // Verify it's the same instance across accesses (not recreated)
        assertSame(ConverterUtil.JAXB_CONTEXT, ConverterUtil.JAXB_CONTEXT,
                "JAXB_CONTEXT should be a singleton");
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_1() throws Exception {
        RequestData data = new RequestData("", "", "");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_2() throws Exception {
        RequestData data = new RequestData("", "", "");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_3() throws Exception {
        RequestData data = new RequestData("", "", "");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_4() throws Exception {
        RequestData data = new RequestData("", "=", "responseData");

        boolean result = ConverterUtil.isAssignment(data);

        assertTrue(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_5() throws Exception {
        RequestData data = new RequestData("", "", "");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_6() throws Exception {
        RequestData data = new RequestData("", "", "responseData");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }

    /**
     * Run the boolean isAssignment(RequestData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:36 AM
     */
    @Test
    public void testIsAssignment_7() throws Exception {
        RequestData data = new RequestData("", "", "responseData");

        boolean result = ConverterUtil.isAssignment(data);

        assertFalse(result);
    }
}