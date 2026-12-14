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

import java.io.IOException;
import java.io.Serializable;
import java.net.NoRouteToHostException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import com.intuit.tank.vm.api.enumerated.*;
import com.intuit.tank.logging.ControllerLoggingConfig;
import com.intuit.tank.tracing.Tracing;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.http.HttpStatus;
import org.apache.http.protocol.HTTP;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.vm.vmManager.VMTracker;
import com.intuit.tank.vm.vmManager.models.CloudVmStatus;
import com.intuit.tank.vm.vmManager.models.VMStatus;
import com.intuit.tank.dao.DataFileDao;
import com.intuit.tank.dao.JobInstanceDao;
import com.intuit.tank.dao.VMImageDao;
import com.intuit.tank.dao.util.ProjectDaoUtil;
import com.intuit.tank.project.DataFile;
import com.intuit.tank.project.JobInstance;
import com.intuit.tank.project.VMInstance;
import com.intuit.tank.util.DataFileUtil;
import com.intuit.tank.vm.agent.messages.AgentAvailability;
import com.intuit.tank.vm.agent.messages.AgentData;
import com.intuit.tank.vm.agent.messages.AgentTestStartData;
import com.intuit.tank.vm.agent.messages.DataFileRequest;
import com.intuit.tank.vm.agent.messages.StandaloneAgentRequest;
import com.intuit.tank.vm.common.AgentCommandAuth;
import com.intuit.tank.vm.perfManager.AgentReloadResult;
import com.intuit.tank.vm.perfManager.StandaloneAgentTracker;
import com.intuit.tank.vm.settings.AgentConfig;
import com.intuit.tank.vm.settings.TankConfig;
import com.intuit.tank.vm.vmManager.JobRequest;
import com.intuit.tank.vm.vmManager.JobVmCalculator;
import com.intuit.tank.vm.vmManager.RegionRequest;
import com.intuit.tank.vm.vmManager.VMTerminator;
import com.intuit.tank.vmManager.environment.EnvironmentFactory;
import org.apache.logging.log4j.message.ObjectMessage;
import tools.jackson.databind.json.JsonMapper;

@Named
@ApplicationScoped
public class JobManager implements Serializable {

    private static final long serialVersionUID = 1L;

    private final HttpClient client = HttpClient.newHttpClient();
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final Logger LOG = LogManager.getLogger(JobManager.class);

    private static final int MAX_RETRIES = 60;
    private static final String AUTHORIZATION = "Authorization";
    private static final long RETRY_SLEEP = 30 * 1000; // 30 second
    // an agent downloads and parses the script before it answers a reload
    private static final long RELOAD_TIMEOUT_MS = 30_000L;

    @Inject
    private VMTracker vmTracker;

    @Inject
    private VMTerminator vmTerminator;

    @Inject
    private StandaloneAgentTracker standaloneTracker;

    @Inject
    private Instance<WorkLoadFactory> workLoadFactoryInstance;

    private Map<String, JobInfo> jobInfoMapLocalCache = new ConcurrentHashMap<>();

    private final Map<String, String> adoptedAgentJobs = new ConcurrentHashMap<>();

    /** The bearer token each agent last registered with, by instance id, which HTTP commands to it carry */
    private final Map<String, String> agentCommandTokens = new ConcurrentHashMap<>();

    private Map<Integer, Integer> dataFileCountMap = new ConcurrentHashMap<Integer, Integer>();

    @Inject
    private TankConfig tankConfig;

    @Inject
    private jakarta.enterprise.inject.Instance<com.intuit.tank.vm.agent.messages.AgentWsCommandSender> wsCommandSenderInstance;

    private final ControllerInitiatedAgentWsClient controllerInitiatedAgentWsClient = new ControllerInitiatedAgentWsClient();

    /**
     * @param id
     * @throws Exception
     */
    public void startJob(int id) {
        IncreasingWorkLoad project = workLoadFactoryInstance.get().getModelRunner(id);
        JobRequest jobRequest = project.getJob();
        jobInfoMapLocalCache.put(Integer.toString(id), new JobInfo(jobRequest));
        ControllerLoggingConfig.initializeControllerThreadContext(jobRequest, tankConfig.getInstanceName(), tankConfig.getControllerBase());
        ControllerLoggingConfig.setupThreadContext();

        if (tankConfig.getStandalone()) {
            JobInstanceDao jobInstanceDao = new JobInstanceDao();
            JobInstance jobInstance = jobInstanceDao.findById(id);
            List<AgentAvailability> agents = standaloneTracker.getAgents(jobRequest.getTotalVirtualUsers());
            if (agents == null) {
                jobInstance.setStatus(JobQueueStatus.Aborted);
                jobInstance.setEndTime(new Date());
                jobInstanceDao.saveOrUpdate(jobInstance);
            } else {
                // start the jobs by sending start commmand
                try {
                    for (AgentAvailability a : agents) {
                        StandaloneAgentRequest standaloneAgentRequest = new StandaloneAgentRequest(
                                Integer.toString(id), a.getInstanceId(), jobRequest.getTotalVirtualUsers());
                        standaloneAgentRequest.setStopBehavior(jobRequest.getStopBehavior());
                        sendRequest(a.getInstanceUrl(), standaloneCommandToken(a.getInstanceId()), standaloneAgentRequest);
                    }
                } catch (Exception e) {
                    LOG.error(new ObjectMessage(Map.of("Message", "Error starting agents: " + e)), e);

                    // TODO: kill any agents that were started
                    jobInstance.setStatus(JobQueueStatus.Aborted);
                    jobInstance.setEndTime(new Date());
                    jobInstanceDao.saveOrUpdate(jobInstance);
                }
            }
        } else {
            project.run();
        }
    }

    private void sendRequest(String instanceUrl, String commandToken, StandaloneAgentRequest standaloneAgentRequest) {
        try {
            String requestBody = JSON_MAPPER
                    .writeValueAsString(standaloneAgentRequest);
            var builder = HttpRequest.newBuilder()
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .uri(URI.create(instanceUrl + AgentCommand.request.getPath()))
                    .header(HTTP.CONTENT_TYPE, "application/json");
            var request = withCommandToken(builder, commandToken).build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new RuntimeException("failed to send standalone start to agent: " + response.toString());
            }
        } catch (IOException | InterruptedException e) {
            LOG.error("Error sending StandaloneAgentRequest : {}", e.getMessage(), e);
        }
    }

    public AgentTestStartData registerAgentForJob(AgentData agentData) {
        return registerAgentForJob(agentData, null);
    }

    /**
     * @param commandToken the bearer token the agent registered with, which HTTP commands to it carry; null if
     *                     it sent none
     */
    public AgentTestStartData registerAgentForJob(AgentData agentData, String commandToken) {
        ControllerLoggingConfig.setupThreadContext();
        LOG.info(new ObjectMessage(Map.of("Message","Received Agent Ready call from " + agentData.getInstanceId() + " with Agent Data: " + agentData)));
        AgentTestStartData ret = null;
        JobInfo jobInfo = jobInfoMapLocalCache.get(agentData.getJobId());
        // TODO: figure out controller restarts
        if (jobInfo != null) { // jobInfo is null if the controller has been restarted
            synchronized (jobInfo) {
                AgentData existingAgent = jobInfo.agentData.stream()
                        .filter(data -> Objects.equals(data.getInstanceId(), agentData.getInstanceId()))
                        .findFirst()
                        .orElse(null);

                int assignedUsers;
                boolean admitted = true;
                if (existingAgent != null) {
                    assignedUsers = existingAgent.getUsers();
                    LOG.info(new ObjectMessage(Map.of("Message", "Duplicate agent registration received for "
                            + agentData.getInstanceId() + " on job " + agentData.getJobId() + ", reusing existing allocation")));
                } else {
                    // a replaced agent that registered gives its place to the one that replaced it
                    if (!jobInfo.hasRoom(agentData.getRegion())) {
                        jobInfo.agentData.stream()
                                .filter(a -> a.getRegion() == agentData.getRegion() && isGone(a.getInstanceId()))
                                .findFirst()
                                .ifPresent(gone -> {
                                    jobInfo.release(gone);
                                    LOG.info(new ObjectMessage(Map.of("Message", "Agent " + gone.getInstanceId()
                                            + " is gone; " + agentData.getInstanceId() + " takes its place in job " + agentData.getJobId())));
                                });
                    }
                    admitted = jobInfo.hasRoom(agentData.getRegion());
                    assignedUsers = admitted ? jobInfo.getUsers(agentData) : 0;
                    agentData.setUsers(assignedUsers);
                    if (!admitted) {
                        LOG.warn(new ObjectMessage(Map.of("Message", "Agent " + agentData.getInstanceId() + " registered for job "
                                + agentData.getJobId() + " in " + agentData.getRegion()
                                + ", which already has all its agents; it gets no share of the load")));
                    }
                }

                if (StringUtils.isNotBlank(commandToken)) {
                    agentCommandTokens.put(agentData.getInstanceId(), commandToken);
                }

                ret = new AgentTestStartData(jobInfo.scripts, assignedUsers, jobInfo.jobRequest.getRampTime());
                ret.setAgentInstanceNum(jobInfo.agentData.size());
                ret.setDataFiles(getDataFileRequests(jobInfo));
                ret.setJobId(agentData.getJobId());
                ret.setSimulationTime(jobInfo.jobRequest.getSimulationTime());
                ret.setStartUsers(jobInfo.jobRequest.getBaselineVirtualUsers());
                ret.setTotalAgents(jobInfo.numberOfMachines);
                ret.setIncrementStrategy(jobInfo.jobRequest.getIncrementStrategy());
                ret.setUserIntervalIncrement(jobInfo.jobRequest.getUserIntervalIncrement());
                ret.setTargetRampRate(jobInfo.jobRequest.getTargetRatePerAgent());
                if (existingAgent == null && admitted) {
                    jobInfo.agentData.add(agentData);
                }
                LOG.info(new ObjectMessage(Map.of("Message", "Agent " + agentData.getInstanceId() + 
                    " added to job " + agentData.getJobId() + ". Total agents now: " + jobInfo.agentData.size() + 
                    "/" + jobInfo.numberOfMachines + ", isFilled: " + jobInfo.isFilled())));
                CloudVmStatus status = vmTracker.getStatus(agentData.getInstanceId());
                if(status != null) {
                    status.setVmStatus(VMStatus.pending);
                    vmTracker.setStatus(status);
                }
                if (jobInfo.isFilled()) {
                    LOG.info(new ObjectMessage(Map.of("Message", "All " + jobInfo.numberOfMachines + 
                        " agents registered for job " + agentData.getJobId() + " - starting test thread")));
                    new Thread( () -> { startTest(jobInfo); }).start();
                }
            }
        }
        return ret;
    }

    /**
     * The registration a WebSocket hello stands for. The hello doesn't say where the agent runs, so its
     * region is the one it was launched in: from the tracker, else the VM image saved at launch, else the
     * job's only region.
     *
     * @return the agent's data, or null if the job has several regions and this agent's is unknown, as
     *         counting it in the wrong one would leave the other short of agents
     */
    public AgentData buildAgentDataForWsHello(String jobId, String instanceId, String instanceUrl, Integer capacity) {
        JobInfo jobInfo = jobInfoMapLocalCache.get(jobId);

        VMRegion region = null;
        int resolvedCapacity = (capacity != null && capacity > 0) ? capacity : 1;

        CloudVmStatus status = vmTracker != null ? vmTracker.getStatus(instanceId) : null;
        if (status != null) {
            region = status.getVmRegion();
        }

        if (jobInfo != null) {
            if (resolvedCapacity <= 0) {
                resolvedCapacity = Math.max(1, jobInfo.jobRequest.getNumUsersPerAgent());
            }
            Set<? extends RegionRequest> regions = jobInfo.jobRequest.getRegions();
            if (region == null && regions != null && regions.size() > 1) {
                region = launchedRegion(instanceId);
                if (region == null) {
                    LOG.error(new ObjectMessage(Map.of("Message", "Cannot tell which of job " + jobId
                            + "'s regions agent " + instanceId + " was launched in; not registering it")));
                    return null;
                }
            }
            if (region == null && regions != null && !regions.isEmpty()) {
                region = regions.iterator().next().getRegion();
            }
        }

        if (region == null) {
            region = VMRegion.US_EAST;
        }

        String resolvedInstanceUrl = StringUtils.isNotBlank(instanceUrl)
                ? instanceUrl
                : "http://localhost:" + (tankConfig != null ? tankConfig.getAgentConfig().getAgentPort() : 8090);

        return new AgentData(jobId, instanceId, resolvedInstanceUrl, resolvedCapacity, region, "unknown");
    }

    /** The region an agent was launched in, from the VM image saved at launch; null if there is none */
    protected VMRegion launchedRegion(String instanceId) {
        try {
            VMInstance image = new VMImageDao().getImageByInstanceId(instanceId);
            return image != null ? image.getRegion() : null;
        } catch (Exception e) {
            LOG.warn(new ObjectMessage(Map.of("Message", "Cannot look up the launch region of " + instanceId + ": " + e)));
            return null;
        }
    }

    /** Whether an agent has been replaced or shut down since it registered */
    private boolean isGone(String instanceId) {
        CloudVmStatus status = vmTracker != null ? vmTracker.getStatus(instanceId) : null;
        return status != null && GONE.contains(status.getVmStatus());
    }

    private static final Set<VMStatus> GONE = EnumSet.of(VMStatus.replaced, VMStatus.terminated, VMStatus.shutting_down);

    private void startTest(final JobInfo info) {
        ControllerLoggingConfig.setupThreadContext();
        String jobId = info.jobRequest.getId();
        LOG.info(new ObjectMessage(Map.of("Message","Sleeping for 30 seconds before starting test, to give time for last agent to process AgentTestStartData.")));
        try {
            Thread.sleep(RETRY_SLEEP);// 30 seconds
        } catch (InterruptedException ignored) { }
        if(info.jobRequest.isUseTwoStep()) { // two-step job start - set agent status to ready and wait for command to start load
            info.agentData // set agent status from pending to ready to run
                    .forEach(agentData -> {
                        CloudVmStatus status = vmTracker.getStatus(agentData.getInstanceId());
                        if (status != null) {
                            status.setVmStatus(VMStatus.ready);
                            vmTracker.setStatus(status);
                        }
                    });
            LOG.info(new ObjectMessage(Map.of("Message", "Waiting for start agents command to start test for job " + jobId)));
            try {
                jobInfoMapLocalCache.get(jobId).latch.await();
            } catch (InterruptedException ignored) {
            }
            LOG.info(new ObjectMessage(Map.of("Message", "Start agents command received - Sending start commands for job " + jobId + " asynchronously to following agents: " +
                    info.agentData.stream().collect(Collectors.toMap(AgentData::getInstanceId, AgentData::getInstanceUrl)))));
        }
        Tracing.inRootSpan("Tank.StartAgents", () -> {
            Tracing.annotate("jobId", jobId);
            sendStartCommands(info, jobId);
        });
    }

    private void sendStartCommands(final JobInfo info, final String jobId) {
        AgentConfig agentConfig = tankConfig != null ? tankConfig.getAgentConfig() : null;
        boolean wsEnabled = agentConfig != null && agentConfig.isCommandWsEnabled();
        LOG.info(new ObjectMessage(Map.of("Message", "[WS] === TRANSPORT MODE: " + (wsEnabled ? "WEBSOCKET" : "HTTP (command-ws-enabled=false)") +
            " === Sending START to " + info.agentData.size() + " agents for job " + jobId)));
        long ackTimeout = 3000L;
        com.intuit.tank.vm.agent.messages.AgentWsCommandSender wsSender = getWsCommandSender();

        info.agentData.parallelStream()
                .forEach(Context.current().wrapConsumer(agentData -> {
                    String instanceId = agentData.getInstanceId();

                    if (wsEnabled) {
                        if (wsSender == null) {
                            LOG.error(new ObjectMessage(Map.of("Message", "[WS] ✗ sender unavailable for agent " + instanceId)));
                            return;
                        }
                        // Wait for WS session + file transfer readiness
                        long waitStart = System.currentTimeMillis();
                        long maxWait = 120_000L;
                        while ((!wsSender.hasSession(instanceId) || !wsSender.isFileTransferReady(instanceId))
                                && (System.currentTimeMillis() - waitStart) < maxWait) {
                            try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
                        }
                        if (!wsSender.hasSession(instanceId)) {
                            LOG.error(new ObjectMessage(Map.of("Message",
                                    "[WS] ✗ No session for " + instanceId + " after " + maxWait + "ms — skipping START")));
                            return;
                        }
                        if (!wsSender.isFileTransferReady(instanceId)) {
                            LOG.error(new ObjectMessage(Map.of("Message",
                                    "[WS] ✗ File transfer not complete for " + instanceId + " after " + maxWait + "ms — skipping START")));
                            return;
                        }
                        boolean acked = wsSender.sendCommand(instanceId, jobId, AgentCommand.start.name(), ackTimeout);
                        if (acked) {
                            LOG.info(new ObjectMessage(Map.of("Message", "[WS] ✓ START to " + instanceId + " SUCCESSFUL for job " + jobId)));
                        } else {
                            LOG.error(new ObjectMessage(Map.of("Message", "[WS] ✗ START to " + instanceId + " FAILED for job " + jobId)));
                        }
                        return;
                    }

                    String url = agentData.getInstanceUrl() + AgentCommand.start.getPath();
                    LOG.info(new ObjectMessage(Map.of("Message", "Sending command to url " + url)));
                    CompletableFuture<?> future = sendCommand(URI.create(url), commandToken(instanceId), MAX_RETRIES);
                    HttpResponse response = (HttpResponse) future.join();
                    if (response != null && Set.of(HttpStatus.SC_OK, HttpStatus.SC_ACCEPTED).contains(response.statusCode())) {
                        LOG.info(new ObjectMessage(Map.of(
                                "Message","Start Command to " + response.uri() + " was SUCCESSFUL for job " + jobId)));
                    } else if (response != null) {
                        LOG.error(new ObjectMessage(Map.of(
                                "Message","Start Command to " + response.uri() + " returned statusCode " + response.statusCode() + " for job " + jobId)));
                    } else {
                        LOG.error(new ObjectMessage(Map.of(
                                "Message","Start Command to returned null response for job " + jobId)));
                    }
                }));
    }

    /**
     * Convert the List of instanceIds to instanceUrls to instanceUris and pass it to sendCommand(List<URI>, retry) to send asynchttp commands.
     * Uses WS transport when available and enabled, falls back to HTTP.
     * @param instanceIds
     * @param cmd
     * @return Array of CompletableFuture that will probably never be looked at.
     */
    public List<CompletableFuture<?>> sendCommand(List<String> instanceIds, AgentCommand cmd) {
        AgentConfig agentConfig = tankConfig != null ? tankConfig.getAgentConfig() : null;
        boolean wsEnabled = agentConfig != null && agentConfig.isCommandWsEnabled();
        long ackTimeout = 3000L;
        LOG.info(new ObjectMessage(Map.of("Message", "[WS] === TRANSPORT MODE: " + (wsEnabled ? "WEBSOCKET" : "HTTP (command-ws-enabled=false)") +
            " === Sending " + cmd + " to " + instanceIds.size() + " agents")));

        com.intuit.tank.vm.agent.messages.AgentWsCommandSender wsSender = getWsCommandSender();

        Map<String, String> instanceJobMap = new HashMap<>();
        if (wsEnabled && wsSender != null) {
            for (String instanceId : instanceIds) {
                for (JobInfo info : jobInfoMapLocalCache.values()) {
                    for (AgentData data : info.agentData) {
                        if (instanceId.equals(data.getInstanceId())) {
                            instanceJobMap.put(instanceId, info.jobRequest.getId());
                        }
                    }
                }
                String adoptedJobId = adoptedAgentJobs.get(instanceId);
                if (adoptedJobId != null) {
                    instanceJobMap.putIfAbsent(instanceId, adoptedJobId);
                }
            }
        }

        if (wsEnabled) {
            List<String> orderedInstanceIds = new ArrayList<>(instanceIds);
            return orderedInstanceIds.parallelStream()
                    .map(instanceId -> {
                        if (wsSender == null) {
                            LOG.error(new ObjectMessage(Map.of("Message", "WS enabled but sender unavailable for command " + cmd)));
                            return CompletableFuture.completedFuture(null);
                        }
                        String jobId = instanceJobMap.get(instanceId);
                        if (jobId == null || !wsSender.hasSession(instanceId)) {
                            LOG.error(new ObjectMessage(Map.of("Message", "WS enabled but no session for agent " + instanceId)));
                            return CompletableFuture.completedFuture(null);
                        }
                        if (cmd == AgentCommand.start && !wsSender.isFileTransferReady(instanceId)) {
                            LOG.warn(new ObjectMessage(Map.of("Message", "WS file transfer not complete for agent " + instanceId)));
                            return CompletableFuture.completedFuture(null);
                        }
                        boolean acked = wsSender.sendCommand(instanceId, jobId, cmd.name(), ackTimeout);
                        if (acked) {
                            LOG.info(new ObjectMessage(Map.of("Message", "WS command " + cmd + " to agent " + instanceId + " succeeded")));
                        } else {
                            LOG.error(new ObjectMessage(Map.of("Message", "WS command " + cmd + " to agent " + instanceId + " failed")));
                        }
                        return CompletableFuture.completedFuture(null);
                    })
                    .collect(Collectors.toList());
        }

        return getAgents(instanceIds).parallelStream()
                .map(agent -> {
                    URI uri = URI.create(agent.getInstanceUrl() + cmd.getPath());
                    return sendCommand(uri, commandToken(agent.getInstanceId()), 0);
                })
                .collect(Collectors.toList());
    }

    /**
     * Tells agents to fetch the job's script again and waits for each to answer. Unlike the other commands, the
     * caller needs to know which agents took the new script, so this reports one result per agent.
     *
     * @param jobId the job whose stored script the agents fetch
     * @param instanceIds the agents to tell
     * @return one result per instanceId, in the same order
     */
    public List<AgentReloadResult> reloadScript(String jobId, List<String> instanceIds) {
        AgentConfig agentConfig = tankConfig != null ? tankConfig.getAgentConfig() : null;
        boolean wsEnabled = agentConfig != null && agentConfig.isCommandWsEnabled();
        LOG.info(new ObjectMessage(Map.of("Message", "Sending " + AgentCommand.reload_script + " for job " + jobId
                + " to " + instanceIds.size() + " agents over " + (wsEnabled ? "WebSocket" : "HTTP"))));

        if (wsEnabled) {
            // a WebSocket agent cannot call the controller, so the script goes to it over the connection
            com.intuit.tank.vm.agent.messages.AgentWsCommandSender wsSender = getWsCommandSender();
            if (wsSender == null) {
                return instanceIds.stream()
                        .map(id -> AgentReloadResult.failed(id, "the controller has no WebSocket sender"))
                        .collect(Collectors.toList());
            }
            byte[] script;
            try {
                script = Files.readAllBytes(ProjectDaoUtil.getScriptFile(jobId).toPath());
            } catch (IOException e) {
                return instanceIds.stream()
                        .map(id -> AgentReloadResult.failed(id, "the controller could not read the job's script: " + e))
                        .collect(Collectors.toList());
            }
            return instanceIds.parallelStream()
                    .map(id -> {
                        String error = wsSender.reloadScript(id, jobId, script, RELOAD_TIMEOUT_MS);
                        return error == null ? AgentReloadResult.reloaded(id) : AgentReloadResult.failed(id, error);
                    })
                    .collect(Collectors.toList());
        }

        Map<String, AgentData> agents = getAgents(instanceIds).stream()
                .collect(Collectors.toMap(AgentData::getInstanceId, agent -> agent, (first, second) -> first));
        return instanceIds.parallelStream()
                .map(id -> {
                    AgentData agent = agents.get(id);
                    return agent != null ? reloadScriptOverHttp(agent)
                            : AgentReloadResult.failed(id, "the agent could not be found");
                })
                .collect(Collectors.toList());
    }

    private AgentReloadResult reloadScriptOverHttp(AgentData agent) {
        String instanceId = agent.getInstanceId();
        URI uri = URI.create(agent.getInstanceUrl() + AgentCommand.reload_script.getPath());
        HttpRequest request = withCommandToken(HttpRequest.newBuilder(uri), commandToken(instanceId))
                .timeout(Duration.ofMillis(RELOAD_TIMEOUT_MS))
                .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code >= 200 && code < 300) {
                return AgentReloadResult.reloaded(instanceId);
            }
            if (code == HttpStatus.SC_NOT_FOUND) {
                return AgentReloadResult.failed(instanceId, "the agent's version cannot reload a script");
            }
            // an agent that turns the script down says why in the body
            String reason = StringUtils.isNotBlank(response.body()) ? response.body().trim()
                    : "the agent answered " + code;
            return AgentReloadResult.failed(instanceId, reason);
        } catch (IOException e) {
            LOG.error(new ObjectMessage(Map.of("Message", "Error sending command to url " + uri + ": " + e)), e);
            return AgentReloadResult.failed(instanceId, "could not reach the agent: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentReloadResult.failed(instanceId, "interrupted while waiting for the agent");
        }
    }

    /**
     * Search the local jobInfo Map Cache to map the instanceId to the instanceUrl.  If not found search AWS with findAgent call
     * @param instanceIds
     * @return List of InstanceUrls
     */
    protected List<String> getInstanceUrl(List<String> instanceIds) {
        return getAgents(instanceIds).stream().map(AgentData::getInstanceUrl).collect(Collectors.toList());
    }

    /**
     * The registered agents with these ids; an agent the controller doesn't know, as after a restart, is looked up in AWS
     * @return the agents found, in no particular order
     */
    protected List<AgentData> getAgents(List<String> instanceIds) {
        final ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        final Context traceContext = Context.current(); // parallelStream workers don't inherit the caller's trace
        return instanceIds.parallelStream()
                .filter(StringUtils::isNotEmpty)
                .map(instanceId -> jobInfoMapLocalCache.values().stream()
                        .flatMap(info -> info.agentData.stream())
                        .filter(data -> instanceId.equals(data.getInstanceId()))
                        .findFirst()
                        .orElseGet(() -> {
                            Thread.currentThread().setContextClassLoader(classLoader);
                            try (Scope ignored = traceContext.makeCurrent()) {
                                return findAgent(instanceId);
                            }
                        })
                )
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * The token HTTP commands to an agent carry: the one it registered with, else the configured agent token,
     * which every agent the controller launched uses. Null when there is neither.
     */
    String commandToken(String instanceId) {
        String token = agentCommandTokens.get(instanceId);
        return token != null ? token : configuredAgentToken();
    }

    /** The token requests to a standalone agent carry: the one it reported its availability with, else the agent token */
    String standaloneCommandToken(String instanceId) {
        String token = standaloneTracker != null ? standaloneTracker.getCommandToken(instanceId) : null;
        return StringUtils.isNotBlank(token) ? token : configuredAgentToken();
    }

    private String configuredAgentToken() {
        String token = tankConfig != null ? tankConfig.getAgentConfig().getAgentToken() : null;
        return StringUtils.isNotBlank(token) ? token : null;
    }

    private static HttpRequest.Builder withCommandToken(HttpRequest.Builder builder, String commandToken) {
        String authorization = AgentCommandAuth.authorizationHeader(commandToken);
        return authorization != null ? builder.header(AUTHORIZATION, authorization) : builder;
    }

    /**
     * If the controller has been rebooted, and jobInfoMapLocalCache doesn't have a registered agent, then search for the instance in each configured region
     * @param instanceId
     * @return AgentData
     */
    private AgentData findAgent(String instanceId) {
        String instanceUrl;
        for (VMRegion region : tankConfig.getVmManagerConfig().getRegions()) {
            Optional<String> instanceUrlOptional = EnvironmentFactory.forRegion(region).findDNSName(instanceId);
            if (instanceUrlOptional.isPresent()) {
                instanceUrl = "http://" + instanceUrlOptional.get() + ":" + tankConfig.getAgentConfig().getAgentPort();
                return new AgentData("0", instanceId, instanceUrl, 0, region, "zone");
            }
        }
        return null;
    }

    /**
     * Send Async http commands
     * @param uri URL endpoint of agent, including command path
     * @param retry count attempts
     * @return CompletableFuture Array
     */
    private CompletableFuture<?> sendCommand(final URI uri, final String commandToken, final int retry) {
        ControllerLoggingConfig.setupThreadContext();
        HttpRequest request = withCommandToken(HttpRequest.newBuilder(uri), commandToken).build();
        LOG.info(new ObjectMessage(Map.of("Message","Sending command to url " + uri)));
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .whenCompleteAsync((response, t) -> {
                    if (t != null) {
                        LOG.error(new ObjectMessage(Map.of("Message","Error sending command to url " + request.uri() + ": " + t.getMessage())), t);
                        if (retry > 0) {
                            try {
                                Thread.sleep(RETRY_SLEEP);// 30 seconds
                            } catch (InterruptedException ignored) {}
                            sendCommand(uri, commandToken, (retry - 1));
                        }
                    }
                }).exceptionally( ex -> {
                    if (ex.getCause().getCause() instanceof NoRouteToHostException) {
                        LOG.error(new ObjectMessage(Map.of("Message","No Route to Host: " + request.uri() + ", validate host connectivity")));
                    } else {
                        LOG.error(new ObjectMessage(Map.of("Message","Exception sending command to url " + request.uri() + ": " + ex.getMessage())), ex);
                    }
                    return null;
                });
    }

    private DataFileRequest[] getDataFileRequests(JobInfo info) {
        List<DataFileRequest> ret = new ArrayList<DataFileRequest>();
        DataFileDao dataFileDao = new DataFileDao();
        boolean setAsDefault = info.jobRequest.getDataFileIds().size() == 1;
        for (Integer id : info.jobRequest.getDataFileIds()) {
            int version = 0;
            DataFile dataFile = dataFileDao.findById(id);
            if (dataFile != null) {
                int numLinesPerAgent = (int) Math.floor(getNumberOfLines(id) / info.numberOfMachines);
                int offset = info.agentData.size() * numLinesPerAgent;
                DataFileRequest dataRequest = new DataFileRequest(dataFile.getPath(), setAsDefault,
                        DataFileUtil.getDataFileServiceUrl(dataFile.getId(), offset, numLinesPerAgent));
                ret.add(dataRequest);
            }
        }
        return ret.toArray(new DataFileRequest[0]);
    }

    private int getNumberOfLines(Integer dataFileId) {
        Integer ret = dataFileCountMap.get(dataFileId);
        if (ret == null) {
            synchronized (dataFileId) {
                ret = 0;
                DataFileDao dfd = new DataFileDao();
                DataFile dataFile = dfd.findById(dataFileId);
                if (dataFile != null) {
                    ret = DataFileUtil.getNumLines(dataFile);
                }
                dataFileCountMap.put(dataFileId, ret);
            }
        }
        return ret;
    }

    private com.intuit.tank.vm.agent.messages.AgentWsCommandSender getWsCommandSender() {
        com.intuit.tank.vm.agent.messages.AgentWsCommandSender staticSender =
                com.intuit.tank.vm.agent.messages.AgentWsCommandSender.getStaticInstance();
        if (staticSender instanceof ControllerInitiatedAgentWsClient) {
            return staticSender;
        }
        // Try CDI injection first
        try {
            if (wsCommandSenderInstance != null && wsCommandSenderInstance.isResolvable()) {
                com.intuit.tank.vm.agent.messages.AgentWsCommandSender sender = wsCommandSenderInstance.get();
                if (sender != null) {
                    return sender;
                }
            }
        } catch (Exception e) {
            LOG.warn(new ObjectMessage(Map.of("Message", "CDI WsCommandSender resolution failed: " + e.getMessage())));
        }
        // Fall back to static holder (Spring-CDI bridge)
        return staticSender;
    }

    public ControllerInitiatedAgentWsClient getControllerInitiatedAgentWsClient() {
        controllerInitiatedAgentWsClient.setVmTracker(vmTracker);
        controllerInitiatedAgentWsClient.setVmTerminator(vmTerminator);
        com.intuit.tank.vm.agent.messages.AgentWsCommandSender.setStaticInstance(controllerInitiatedAgentWsClient);
        return controllerInitiatedAgentWsClient;
    }

    /**
     * Routes commands to a running agent that this controller process did not launch (e.g. after a restart).
     */
    public void adoptAgent(String instanceId, String jobId) {
        adoptedAgentJobs.put(instanceId, jobId);
    }

    public void startAgents(String jobId){
        LOG.info(new ObjectMessage(Map.of("Message","Sending start agents command to start test for job " + jobId)));
        if(!jobInfoMapLocalCache.get(jobId).isStarted()){
            jobInfoMapLocalCache.get(jobId).start();
        }
    }

    private static class JobInfo {
        public String scripts;
        private JobRequest jobRequest;
        private Set<AgentData> agentData = new HashSet<AgentData>();
        private Map<RegionRequest, Integer> userMap = new HashMap<RegionRequest, Integer>();
        private int numberOfMachines;
        private final CountDownLatch latch = new CountDownLatch(1);

        public JobInfo(JobRequest jobRequest) {
            super();
            this.jobRequest = jobRequest;
            initializeUserMap(jobRequest);
            scripts = jobRequest.getScriptsXmlUrl();
        }

        /** Whether every region has its agents (or, for an increasing job, its users) */
        public boolean isFilled() {
            for (Integer i : userMap.values()) {
                if (i > 0) {
                    return false;
                }
            }
            return true;
        }

        /** Whether a new agent in this region gets a place: a region of the job still short of agents or users */
        public boolean hasRoom(VMRegion region) {
            return userMap.entrySet().stream().anyMatch(e -> e.getKey().getRegion() == region && e.getValue() > 0);
        }

        /** Gives back a registered agent's place, as if it had never registered */
        public void release(AgentData agent) {
            agentData.remove(agent);
            for (Map.Entry<RegionRequest, Integer> e : userMap.entrySet()) {
                if (e.getKey().getRegion() == agent.getRegion()) {
                    boolean byUsers = jobRequest.getIncrementStrategy().equals(IncrementStrategy.increasing);
                    e.setValue(e.getValue() + (byUsers ? agent.getUsers() : 1));
                    return;
                }
            }
        }

        public void start() {
            latch.countDown();
        }

        public boolean isStarted() {
            return latch.getCount() == 0;
        }

        public int getUsers(AgentData agent) {
            int ret = 0;
            VMRegion region = agent.getRegion();
            IncrementStrategy workloadType = jobRequest.getIncrementStrategy();
            for (RegionRequest r : jobRequest.getRegions()) {
                if (region != r.getRegion()) continue;

                if (workloadType.equals(IncrementStrategy.increasing) && Integer.parseInt(r.getUsers()) > 0) {
                    int numUsersRemaining = userMap.get(r);
                    ret = Math.min(agent.getCapacity(), numUsersRemaining);
                    userMap.put(r, numUsersRemaining - ret);
                    break;
                } else if (Integer.parseInt(r.getPercentage()) > 0) {
                    int numAgentsRemaining = userMap.get(r);
                    userMap.put(r, numAgentsRemaining - 1);
                    break;
                }
            }
            return ret;
        }

        private void initializeUserMap(JobRequest request) {
            IncrementStrategy workloadType = jobRequest.getIncrementStrategy();
            for (RegionRequest r : request.getRegions()) {
                if(workloadType.equals(IncrementStrategy.increasing)) {
                    int numUsers = NumberUtils.toInt(r.getUsers());
                    if (numUsers > 0) {
                        userMap.put(r, numUsers);
                        numberOfMachines += JobVmCalculator.getMachinesForAgent(numUsers, request.getNumUsersPerAgent());
                    }
                } else {
                    Map<RegionRequest, Integer> regionAllocation = JobVmCalculator.getMachinesForAgentByUserPercentage(request.getNumAgents(), request.getRegions());
                    int numAgents = regionAllocation.get(r);
                    if (numAgents > 0) {
                        userMap.put(r, numAgents);
                        numberOfMachines += numAgents;
                    }
                }
            }
        }
    }
}
