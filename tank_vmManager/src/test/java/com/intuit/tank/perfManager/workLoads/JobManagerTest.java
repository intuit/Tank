package com.intuit.tank.perfManager.workLoads;

/*
 * #%L
 * VmManager
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.intuit.tank.vm.agent.messages.AgentData;
import com.intuit.tank.vm.agent.messages.AgentTestStartData;
import com.intuit.tank.vm.agent.messages.AgentWsCommandSender;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.api.enumerated.AgentCommand;
import com.intuit.tank.vm.api.enumerated.IncrementStrategy;
import com.intuit.tank.vm.settings.AgentConfig;
import com.intuit.tank.vm.settings.TankConfig;
import com.intuit.tank.vm.vmManager.JobRequest;

/**
 * The class <code>JobManagerTest</code> contains tests for the class <code>{@link JobManager}</code>.
 * 
 * @generatedBy CodePro at 9/10/14 10:40 AM
 */
public class JobManagerTest {
    /**
     * Run the JobManager() constructor test.
     * 
     * @generatedBy CodePro at 9/10/14 10:40 AM
     */
    @Test
    public void testJobManager_1()
            throws Exception {
        JobManager result = new JobManager();
        assertNotNull(result);
    }

    /**
     * Run the AgentTestStartData registerAgentForJob(AgentData) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:40 AM
     */
    @Test
    public void testRegisterAgentForJob()
            throws Exception {
        JobManager fixture = new JobManager();
        AgentData agent = new AgentData("", "", "", 1, VMRegion.ASIA_1, "");
        AgentTestStartData result = fixture.registerAgentForJob(agent);

        assertNull(result);
    }

    /**
     * Run the FutureTask<AgentData> sendCommand(String,WatsAgentCommand) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 10:40 AM
     */
    @Test
    public void testSendCommand_1() {
        JobManager fixture = new JobManager();
        List<String> instanceId = Collections.singletonList("");
        AgentCommand cmd = AgentCommand.kill;

        List<CompletableFuture<?>> result = fixture.sendCommand(instanceId, cmd);

        assertEquals(0, result.size());
    }

    @Test
    public void testSendCommand_2() {
        JobManager fixture = new JobManager();
        List<String> instanceId = new LinkedList<>();
        AgentCommand cmd = AgentCommand.kill;

        List<CompletableFuture<?>> result = fixture.sendCommand(instanceId, cmd);

        assertEquals(0, result.size());
    }

    @Test
    public void testReloadScriptOverHttpReportsWhatEachAgentAnswered() throws Exception {
        java.util.List<String> authorizations = new java.util.concurrent.CopyOnWriteArrayList<>();
        com.sun.net.httpserver.HttpServer agents = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        // three agents behind one server: one reloads, one turns the script down, one is too old to know the command
        agents.createContext("/ok/reload_script", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            answer(exchange, 202, "Received command /reload_script");
        });
        agents.createContext("/rejects/reload_script", exchange ->
                answer(exchange, 409, "The new script does not fit the running test: test plan 1 changed\n"));
        agents.createContext("/old", exchange -> answer(exchange, 404, "Not Found"));
        agents.start();
        try {
            String base = "http://127.0.0.1:" + agents.getAddress().getPort();
            JobManager fixture = new JobManager();
            // seedJobInfoCache replaces the cache, so gather each agent's entry and put them back together
            Field cacheField = JobManager.class.getDeclaredField("jobInfoMapLocalCache");
            cacheField.setAccessible(true);
            Map<String, Object> registered = new HashMap<>();
            String[][] agentUrls = { { "42", "i-ok", base + "/ok" }, { "43", "i-rejects", base + "/rejects" },
                    { "44", "i-old", base + "/old" }, { "45", "i-down", "http://127.0.0.1:1" } };
            for (String[] agent : agentUrls) {
                seedJobInfoCache(fixture, agent[0], agent[1], agent[2]);
                @SuppressWarnings("unchecked")
                Map<String, Object> seeded = (Map<String, Object>) cacheField.get(fixture);
                registered.putAll(seeded);
            }
            setField(fixture, "jobInfoMapLocalCache", registered);

            List<com.intuit.tank.vm.perfManager.AgentReloadResult> results =
                    fixture.reloadScript("42", List.of("i-ok", "i-rejects", "i-old", "i-down", ""));

            assertEquals(5, results.size());
            assertEquals(com.intuit.tank.vm.perfManager.AgentReloadResult.reloaded("i-ok"), results.get(0));
            assertEquals(com.intuit.tank.vm.perfManager.AgentReloadResult.failed("i-rejects",
                    "The new script does not fit the running test: test plan 1 changed"), results.get(1));
            assertEquals(com.intuit.tank.vm.perfManager.AgentReloadResult.failed("i-old",
                    "the agent's version cannot reload a script"), results.get(2));
            assertFalse(results.get(3).ok());
            assertTrue(results.get(3).message().startsWith("could not reach the agent"), results.get(3).message());
            assertEquals(com.intuit.tank.vm.perfManager.AgentReloadResult.failed("",
                    "the agent could not be found"), results.get(4));
            // no token is configured or registered for this agent, so none is sent
            assertEquals(List.of("null"), authorizations);
        } finally {
            agents.stop(0);
        }
    }

    @Test
    public void testReloadScriptOverWebSocketSendsTheStoredScript(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        JobManager fixture = new JobManager();
        AgentConfig agentConfig = mock(AgentConfig.class);
        when(agentConfig.isCommandWsEnabled()).thenReturn(true);
        TankConfig tankConfig = mock(TankConfig.class);
        when(tankConfig.getAgentConfig()).thenReturn(agentConfig);
        setField(fixture, "tankConfig", tankConfig);
        @SuppressWarnings("unchecked")
        Instance<AgentWsCommandSender> wsSenderInstance = mock(Instance.class);
        AgentWsCommandSender wsSender = mock(AgentWsCommandSender.class);
        when(wsSenderInstance.isResolvable()).thenReturn(true);
        when(wsSenderInstance.get()).thenReturn(wsSender);
        setField(fixture, "wsCommandSenderInstance", wsSenderInstance);
        byte[] script = "<workload/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.file.Path stored = java.nio.file.Files.write(dir.resolve("42"), script);
        when(wsSender.reloadScript(eq("i-1"), eq("42"), org.mockito.AdditionalMatchers.aryEq(script), anyLong())).thenReturn(null);
        when(wsSender.reloadScript(eq("i-2"), eq("42"), org.mockito.AdditionalMatchers.aryEq(script), anyLong())).thenReturn("the agent did not answer");

        try (org.mockito.MockedStatic<com.intuit.tank.dao.util.ProjectDaoUtil> daoUtil =
                     mockStatic(com.intuit.tank.dao.util.ProjectDaoUtil.class)) {
            daoUtil.when(() -> com.intuit.tank.dao.util.ProjectDaoUtil.getScriptFile("42")).thenReturn(stored.toFile());

            assertEquals(List.of(com.intuit.tank.vm.perfManager.AgentReloadResult.reloaded("i-1"),
                            com.intuit.tank.vm.perfManager.AgentReloadResult.failed("i-2", "the agent did not answer")),
                    fixture.reloadScript("42", List.of("i-1", "i-2")));

            // a script that cannot be read fails every agent without telling any
            daoUtil.when(() -> com.intuit.tank.dao.util.ProjectDaoUtil.getScriptFile("43"))
                    .thenReturn(dir.resolve("missing").toFile());
            List<com.intuit.tank.vm.perfManager.AgentReloadResult> unread = fixture.reloadScript("43", List.of("i-1"));
            assertFalse(unread.get(0).ok());
            verify(wsSender, never()).reloadScript(anyString(), eq("43"), any(), anyLong());
        }
    }

    private static void answer(com.sun.net.httpserver.HttpExchange exchange, int code, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, bytes.length);
        try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    public void testGetInstanceUrl() {
        JobManager fixture = new JobManager();
        List<String> instanceId = Collections.singletonList("");

        List<String> result = fixture.getInstanceUrl(instanceId);

        assertTrue(result.isEmpty());
    }

    /**
     * When WS sender is not injected (null), sendCommand should use HTTP path only.
     * Uses empty string instanceId (same pattern as existing tests) to avoid
     * hitting findAgent which requires tankConfig.
     */
    @Test
    public void testSendCommandWithNoWsSender() {
        JobManager fixture = new JobManager();
        // wsCommandSenderInstance is null (not injected) — should fall through to HTTP
        // Empty string is filtered out by StringUtils.isNotEmpty in getInstanceUrl
        List<String> instanceIds = Collections.singletonList("");
        AgentCommand cmd = AgentCommand.stop;

        // Should not throw, should return empty (no resolvable URL)
        List<CompletableFuture<?>> result = fixture.sendCommand(instanceIds, cmd);
        assertEquals(0, result.size());
    }

    /**
     * When WS sender is not injected, empty instanceId list should return empty results.
     */
    @Test
    public void testSendCommandEmptyListWithNoWsSender() {
        JobManager fixture = new JobManager();
        List<CompletableFuture<?>> result = fixture.sendCommand(Collections.emptyList(), AgentCommand.start);
        assertEquals(0, result.size());
    }

    @Test
    public void testSendCommandStartSkippedWhenFileTransferNotReady() throws Exception {
        JobManager fixture = new JobManager();
        String jobId = "job-3";
        String instanceId = "i-22222";
        String instanceUrl = "http://127.0.0.1:8090";
        seedJobInfoCache(fixture, jobId, instanceId, instanceUrl);

        AgentConfig agentConfig = mock(AgentConfig.class);
        when(agentConfig.isCommandWsEnabled()).thenReturn(true);

        TankConfig tankConfig = mock(TankConfig.class);
        when(tankConfig.getAgentConfig()).thenReturn(agentConfig);
        setField(fixture, "tankConfig", tankConfig);

        AgentWsCommandSender wsSender = mock(AgentWsCommandSender.class);
        when(wsSender.hasSession(instanceId)).thenReturn(true);
        when(wsSender.isFileTransferReady(instanceId)).thenReturn(false);

        @SuppressWarnings("unchecked")
        Instance<AgentWsCommandSender> wsSenderInstance = mock(Instance.class);
        when(wsSenderInstance.isResolvable()).thenReturn(true);
        when(wsSenderInstance.get()).thenReturn(wsSender);
        setField(fixture, "wsCommandSenderInstance", wsSenderInstance);

        List<CompletableFuture<?>> result = fixture.sendCommand(Collections.singletonList(instanceId), AgentCommand.start);

        assertEquals(1, result.size());
        assertTrue(result.get(0).isDone());
        assertNull(result.get(0).join());
        verify(wsSender, never()).sendCommand(anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    public void testSendCommandRoutesToAdoptedAgentAfterControllerRestart() throws Exception {
        JobManager fixture = new JobManager();
        String instanceId = "i-adopted";

        AgentConfig agentConfig = mock(AgentConfig.class);
        when(agentConfig.isCommandWsEnabled()).thenReturn(true);
        TankConfig tankConfig = mock(TankConfig.class);
        when(tankConfig.getAgentConfig()).thenReturn(agentConfig);
        setField(fixture, "tankConfig", tankConfig);

        AgentWsCommandSender wsSender = mock(AgentWsCommandSender.class);
        when(wsSender.hasSession(instanceId)).thenReturn(true);
        when(wsSender.sendCommand(eq(instanceId), eq("16156"), eq("pause_ramp"), anyLong())).thenReturn(true);
        @SuppressWarnings("unchecked")
        Instance<AgentWsCommandSender> wsSenderInstance = mock(Instance.class);
        when(wsSenderInstance.isResolvable()).thenReturn(true);
        when(wsSenderInstance.get()).thenReturn(wsSender);
        setField(fixture, "wsCommandSenderInstance", wsSenderInstance);

        fixture.adoptAgent(instanceId, "16156");
        fixture.sendCommand(Collections.singletonList(instanceId), AgentCommand.pause_ramp);

        verify(wsSender).sendCommand(eq(instanceId), eq("16156"), eq("pause_ramp"), anyLong());
    }

    private void seedJobInfoCache(JobManager fixture, String jobId, String instanceId, String instanceUrl) throws Exception {
        JobRequest jobRequest = mock(JobRequest.class);
        when(jobRequest.getIncrementStrategy()).thenReturn(IncrementStrategy.increasing);
        when(jobRequest.getRegions()).thenReturn(Collections.emptySet());
        when(jobRequest.getScriptsXmlUrl()).thenReturn("script.xml");
        when(jobRequest.getId()).thenReturn(jobId);
        when(jobRequest.getNumUsersPerAgent()).thenReturn(1);

        Class<?> jobInfoClass = Class.forName("com.intuit.tank.perfManager.workLoads.JobManager$JobInfo");
        Constructor<?> ctor = jobInfoClass.getDeclaredConstructor(JobRequest.class);
        ctor.setAccessible(true);
        Object jobInfo = ctor.newInstance(jobRequest);

        Field agentDataField = jobInfoClass.getDeclaredField("agentData");
        agentDataField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<AgentData> agentData = (Set<AgentData>) agentDataField.get(jobInfo);
        agentData.add(new AgentData(jobId, instanceId, instanceUrl, 1, VMRegion.US_EAST_2, "zone-a"));

        Map<String, Object> cache = new HashMap<>();
        cache.put(jobId, jobInfo);
        setField(fixture, "jobInfoMapLocalCache", cache);
    }

    private void setField(JobManager fixture, String fieldName, Object value) throws Exception {
        Field field = JobManager.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(fixture, value);
    }
}