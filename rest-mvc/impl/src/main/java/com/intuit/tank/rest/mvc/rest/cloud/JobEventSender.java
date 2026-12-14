/**
 *  Copyright 2015-2023 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.rest.mvc.rest.cloud;

import com.intuit.tank.dao.JobInstanceDao;
import com.intuit.tank.dao.WorkloadDao;
import com.intuit.tank.dao.util.ProjectDaoUtil;
import com.intuit.tank.harness.data.HDWorkload;
import com.intuit.tank.perfManager.workLoads.JobManager;
import com.intuit.tank.project.JobInstance;
import com.intuit.tank.project.Workload;
import com.intuit.tank.vm.vmManager.models.CloudVmStatus;
import com.intuit.tank.vm.vmManager.models.CloudVmStatusContainer;
import com.intuit.tank.vm.vmManager.models.VMStatus;
import com.intuit.tank.transform.scriptGenerator.ConverterUtil;
import com.intuit.tank.vm.api.enumerated.JobLifecycleEvent;
import com.intuit.tank.vm.api.enumerated.JobQueueStatus;
import com.intuit.tank.vm.api.enumerated.JobStatus;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.event.JobEvent;
import com.intuit.tank.vm.perfManager.AgentChannel;
import com.intuit.tank.vm.perfManager.AgentReloadResult;
import com.intuit.tank.vm.agent.messages.AgentWsCommandSender;
import com.intuit.tank.rest.mvc.AgentCommandWebSocketHandler;
import com.intuit.tank.vm.settings.TankConfig;
import com.intuit.tank.vm.vmManager.VMTerminator;
import com.intuit.tank.vm.vmManager.VMTracker;
import com.intuit.tank.vmManager.environment.EnvironmentFactory;
import com.intuit.tank.vmManager.environment.RecordedRegionLookup;

import com.intuit.tank.tracing.Tracing;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;

@Named
@RequestScoped
public class JobEventSender {

    private static final Logger LOG = LogManager.getLogger(JobEventSender.class);

    @Inject
    private VMTracker vmTracker;

    @Inject
    private VMTerminator terminator;

    @Inject
    private JobManager jobManager;

    @Inject
    private AgentChannel agentChannel;

    @Inject
    private Event<JobEvent> jobEventProducer;

    public String startJob(String jobId) {
        Tracing.inSpan("Start.Job." + jobId, () -> {
            synchronized (JobLockManager.getLock(jobId)) {
                JobInstanceDao jobInstanceDao = new JobInstanceDao();
                JobInstance job = jobInstanceDao.findById(Integer.valueOf(jobId));
                if (job == null) {
                    LOG.warn("startJob called for non-existent job id={} — skipping", jobId);
                    return;
                }
                if (job.getStatus() != JobQueueStatus.Created) {
                    LOG.warn("startJob called for job id={} with status={} — only Created jobs can be started", jobId, job.getStatus());
                    return;
                }
                job.setStatus(JobQueueStatus.Starting);
                jobInstanceDao.saveOrUpdate(job);

                java.io.File scriptFile = ProjectDaoUtil.getScriptFile(jobId);
                if (!scriptFile.exists()) {
                    ProjectDaoUtil.storeScriptFile(jobId, getScriptString(job));
                }

                vmTracker.removeStatusForJob(jobId);
                jobManager.startJob(job.getId());
                jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.AGENT_LAUNCHED));
            }
        });
        return jobId;
    }

    public String startAgents(String jobId) {
        Tracing.inSpan("Start.Agents." + jobId, () -> {
            JobInstanceDao jobInstanceDao = new JobInstanceDao();
            JobInstance job = jobInstanceDao.findById(Integer.valueOf(jobId));
            if (job == null) {
                LOG.warn("startAgents called for non-existent job id={} — skipping", jobId);
                return;
            }
            if (job.getStatus() == JobQueueStatus.Deleted) {
                LOG.warn("startAgents called for job id={} with status=Deleted — deleted jobs cannot start agents", jobId);
                return;
            }
            if (job.getStatus() != JobQueueStatus.Starting) {
                LOG.warn("startAgents called for job id={} with status={} — only Starting jobs can start agents", jobId, job.getStatus());
                return;
            }
            jobManager.startAgents(jobId);
            jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_STARTED));
        });
        return jobId;
    }

    /**
     * Use the AWS SDK to terminate instances.
     * If no instances can be found, set jobStatus to Completed
     */
    public void killJob(String jobId, boolean fireEvent) {
        List<String> instanceIds = getInstancesForJob(jobId);
        vmTracker.stopJob(jobId);
        if (instanceIds.isEmpty()) {
            JobInstanceDao dao = new JobInstanceDao();
            JobInstance job = dao.findById(Integer.parseInt(jobId));
            if (job != null && job.getStatus() != JobQueueStatus.Deleted) {
                job.setStatus(JobQueueStatus.Completed);
                job.setEndTime(new Date());
                dao.saveOrUpdate(job);
            }
        } else {
            killInstances(instanceIds);
        }

        if (fireEvent) {
            jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_KILLED));
        }
    }

    public void killJob(String jobId) {
        killJob(jobId, true);
    }

    public Set<CloudVmStatusContainer> killAllJobs() {
    	Set<CloudVmStatusContainer> jobs = vmTracker.getAllJobs();
        for (CloudVmStatusContainer job : jobs) {
            String jobId = job.getJobId();
            killJob(jobId, true);
        }
    	return jobs;
    }

    public void killInstance(String instanceId) { killInstances(Collections.singletonList(instanceId)); }

    public void killInstances(List<String> instanceIds) {
        agentChannel.killAgents(instanceIds);

        if (!vmTracker.isDevMode()) {
            Map<VMRegion, List<String>> byRegion = EnvironmentFactory.groupByRegion(instanceIds,
                    this::launchedRegion, new TankConfig().getVmManagerConfig().getRegions());
            for (Map.Entry<VMRegion, List<String>> entry : byRegion.entrySet()) {
                EnvironmentFactory.forRegion(entry.getKey()).killInstances(entry.getValue());
            }
        }
        String jobId = null;
        for (String instanceId : instanceIds) {
            CloudVmStatus existingStatus = vmTracker.getStatus(instanceId);
            if (existingStatus == null) {
                LOG.warn("No status found for instance " + instanceId + " - skipping status update");
                continue;
            }
            CloudVmStatus status = new CloudVmStatus(existingStatus);
            status.setCurrentUsers(0);
            status.setEndTime(new Date());
            status.setJobStatus(JobStatus.Completed);
            status.setVmStatus(VMStatus.terminated);
            vmTracker.setStatus(status);
            jobId = status.getJobId();
        }
        if (jobId != null) {
            checkJobStatus(jobId);
        }
    }

    /**
     * The region an instance was launched in: from its tracked status, else from the vm_instance table, else null.
     */
    private VMRegion launchedRegion(String instanceId) {
        CloudVmStatus status = vmTracker.getStatus(instanceId);
        if (status != null && status.getVmRegion() != null) {
            return status.getVmRegion();
        }
        return new RecordedRegionLookup().apply(instanceId);
    }

    public Set<CloudVmStatusContainer> stopAllJobs() {
    	Set<CloudVmStatusContainer> jobs = vmTracker.getAllJobs();
        for (CloudVmStatusContainer job : jobs) {
            String jobId = (job).getJobId();
            List<String> instanceIds = getInstancesForJob(jobId);
            vmTracker.stopJob(jobId);
            stopAgents(instanceIds);
            jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_STOPPED));
        }
    	return jobs;
    }

    public void stopJob(String jobId) {
        List<String> instanceIds = getInstancesForJob(jobId);
        vmTracker.stopJob(jobId);
        stopAgents(instanceIds);
        jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_STOPPED));
    }

    public void stopAgent(String instanceId) {
        stopAgents(Collections.singletonList(instanceId));

    }

    public void stopAgents(List<String> instanceIds) {
        agentChannel.stopAgents(instanceIds);
    }

    public void pauseJob(String jobId) {
        List<String> instanceIds = getInstancesForJob(jobId);
        pauseAgents(instanceIds);
        jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_PAUSED));
    }

    public void pauseAgent(String instanceId) {
        pauseAgents(Collections.singletonList(instanceId));
    }

    public void pauseAgents(List<String> instanceIds) {
        agentChannel.pauseAgents(instanceIds);
    }

    public void restartJob(String jobId) {
        List<String> instanceIds = getInstancesForJob(jobId);
        restartAgents(instanceIds);
        jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.JOB_RESUMED));
    }

    public void restartAgent(String instanceId) {
        restartAgents(Collections.singletonList(instanceId));
    }

    public void restartAgents(List<String> instanceIds) {
        agentChannel.restartAgents(instanceIds);
    }

    public void pauseRampInstance(String instanceId) {
        pauseRampInstances(Collections.singletonList(instanceId));
    }

    public void pauseRampJob(String jobId) {
        List<String> instanceIds = getInstancesForJob(jobId);
        pauseRampInstances(instanceIds);
        jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.RAMP_PAUSED));
    }

    public void pauseRampInstances(List<String> instanceIds) {
        agentChannel.pauseRamp(instanceIds);
    }

    public void resumeRampInstance(String instanceId) {
        resumeRampInstances(Collections.singletonList(instanceId));
    }

    public void resumeRampJob(String jobId) {
        List<String> instanceIds = getInstancesForJob(jobId);
        resumeRampInstances(instanceIds);
        jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.RAMP_RESUMED));
    }

    public void resumeRampInstances(List<String> instanceIds) {
        agentChannel.resumeRamp(instanceIds);
    }

    /**
     * Rebuilds a running job's script from the project as it is saved now and has the job's agents fetch it. Users
     * the agents start afterwards run the new script; users already running finish on the old one.
     *
     * @return what each agent answered
     * @throws ScriptReloadRejectedException
     *             if the project's test plans no longer line up with the running job, or no agent is running it.
     *             The stored script is left as it was
     */
    public List<AgentReloadResult> reloadScriptForJob(String jobId) {
        List<String> instanceIds = new ArrayList<>();
        CloudVmStatusContainer statuses = vmTracker.getVmStatusForJob(jobId);
        if (statuses != null) {
            statuses.getStatuses().stream()
                    .filter(s -> s.getVmStatus() == VMStatus.running || s.getVmStatus() == VMStatus.rampPaused)
                    .map(CloudVmStatus::getInstanceId)
                    .forEach(instanceIds::add);
        }
        return reloadScript(jobId, instanceIds);
    }

    /**
     * As {@link #reloadScriptForJob(String)}, for one agent. The job has a single stored script, so agents that
     * join the job later also get the new version.
     */
    public List<AgentReloadResult> reloadScriptForAgent(String instanceId) {
        CloudVmStatus status = vmTracker.getStatus(instanceId);
        if (status == null) {
            throw new ScriptReloadRejectedException("Agent " + instanceId + " is not running a job");
        }
        return reloadScript(status.getJobId(), Collections.singletonList(instanceId));
    }

    private List<AgentReloadResult> reloadScript(String jobId, List<String> instanceIds) {
        if (instanceIds.isEmpty()) {
            throw new ScriptReloadRejectedException("Job " + jobId + " has no running agents to reload the script on");
        }
        List<AgentReloadResult> results;
        synchronized (JobLockManager.getLock(jobId)) {
            JobInstance job = new JobInstanceDao().findById(Integer.valueOf(jobId));
            if (job == null) {
                throw new ScriptReloadRejectedException("Job " + jobId + " no longer exists");
            }
            String script = getScriptString(job);
            File stored = ProjectDaoUtil.getScriptFile(jobId);
            if (stored.exists()) {
                // agents check this too; checking here keeps the stored script in step with what they run
                String difference;
                try {
                    HDWorkload running = ConverterUtil.parseWorkloadXML(Files.readString(stored.toPath(), StandardCharsets.UTF_8));
                    difference = running.layoutDifference(ConverterUtil.parseWorkloadXML(script));
                } catch (IOException e) {
                    throw new ScriptReloadRejectedException("Could not read the script job " + jobId + " is running: " + e);
                }
                if (difference != null) {
                    throw new ScriptReloadRejectedException("The project's scripts no longer fit the running job: "
                            + difference + ". A reload can change what the test plans run, not the plans themselves");
                }
            }
            ProjectDaoUtil.storeScriptFile(jobId, script);
            if (AgentWsCommandSender.getStaticInstance() instanceof AgentCommandWebSocketHandler handler) {
                handler.clearJobCache(jobId);
            }
            results = agentChannel.reloadScript(jobId, instanceIds);
        }
        long reloaded = results.stream().filter(AgentReloadResult::ok).count();
        results.stream().filter(r -> !r.ok())
                .forEach(r -> LOG.warn("Agent {} of job {} did not reload its script: {}", r.instanceId(), jobId, r.message()));
        if (reloaded > 0) {
            jobEventProducer.fire(new JobEvent(jobId, "", JobLifecycleEvent.SCRIPT_RELOADED)
                    .addContextEntry("agentsReloaded", Long.toString(reloaded))
                    .addContextEntry("agentsFailed", Long.toString(results.size() - reloaded)));
        }
        return results;
    }

    /** A script reload that was turned down before any agent was told; the message says why. */
    public static class ScriptReloadRejectedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ScriptReloadRejectedException(String message) {
            super(message);
        }
    }

    private List<String> getInstancesForJob(String jobId) {
        List<String> instanceIds = new ArrayList<String>();
        CloudVmStatusContainer statuses = vmTracker.getVmStatusForJob(jobId);
        if (statuses != null) {
            instanceIds = statuses.getStatuses().stream()
                .filter(s -> {
                    VMStatus vmStatus = s.getVmStatus();
                    // Only exclude instances that no longer exist on AWS
                    return vmStatus != VMStatus.replaced && vmStatus != VMStatus.terminated;
                })
                .map(CloudVmStatus::getInstanceId)
                .collect(Collectors.toList());
        }
        return instanceIds;
    }

    // Agent/VM Status Methods

    public CloudVmStatus getVmStatus(String instanceId) {
        return vmTracker.getStatus(instanceId);
    }

    public void setVmStatus(final String instanceId, final CloudVmStatus status) {
        vmTracker.setStatus(status);
        if (status.getJobStatus() == JobStatus.Completed
                || status.getVmStatus() == VMStatus.terminated
                || status.getVmStatus() == VMStatus.replaced) {
            // will terminate instance after waiting for some cleanup time
            terminator.terminate(status.getInstanceId());
            // check job status and kill off instances appropriately
            checkJobStatus(status.getJobId());
        }
    }

    public CloudVmStatusContainer getVmStatusForJob(String jobId) {
        return vmTracker.getVmStatusForJob(jobId);
    }

    public void checkJobStatus(String jobId) {
        CloudVmStatusContainer container = vmTracker.getVmStatusForJob(jobId);
        LOG.info("Checking Job Status to see if we can kill reporting instances. Container=" + container);
        if (container != null) {
            if (container.getEndTime() != null) {
                JobInstanceDao dao = new JobInstanceDao();
                // hack to see if this is an automatino job

                // set the status of the JobInstance to finished.
                JobInstance finishedJob = dao.findById(Integer.valueOf(jobId));
                if (finishedJob != null && finishedJob.getEndTime() == null
                        && finishedJob.getStatus() != JobQueueStatus.Deleted) {
                    finishedJob.setEndTime(new Date());
                    finishedJob.setStatus(JobQueueStatus.Completed);
                    dao.saveOrUpdate(finishedJob);
                }
                List<JobQueueStatus> statuses = Arrays.asList(JobQueueStatus.Running,JobQueueStatus.Starting );
                List<JobInstance> instances = dao.getForStatus(statuses);
                LOG.info("Checking Job Status to see if we can kill reporting instances. found running instances: "
                        + instances.size());
                boolean killModal = true;
                boolean killNonRegional = true;

                for (JobInstance job : instances) {
                    CloudVmStatusContainer statusForJob = vmTracker.getVmStatusForJob(Integer.toString(job.getId()));
                    if (!jobId.equals(Integer.toString(job.getId())) && statusForJob != null
                            && statusForJob.getEndTime() == null) {
                        LOG.info("Found another job that is not finished: " + job);
                    }
                }
                if (killNonRegional || killModal) {
                    for (CloudVmStatusContainer statusForJob : vmTracker.getAllJobs()) {
                        if (statusForJob.getEndTime() == null && !NumberUtils.isCreatable(statusForJob.getJobId())) {
                            killNonRegional = false;
                            killModal = false;
                            LOG.info("Cannot kill Reporting instances because of automation job id: "
                                    + statusForJob.getJobId());
                        }
                    }
                }
            } else {
                LOG.info("Container does not have end time set so cannot kill reporting instances.");
            }
        }

    }

    public static String getScriptString(JobInstance job) {
        WorkloadDao dao = new WorkloadDao();
        Workload workload = dao.findById(job.getWorkloadId());
        workload.getTestPlans();
        dao.loadScriptsForWorkload(workload);
        HDWorkload hdWorkload = ConverterUtil.convertWorkload(workload, job);
        return ConverterUtil.getWorkloadXML(hdWorkload);
    }
}
