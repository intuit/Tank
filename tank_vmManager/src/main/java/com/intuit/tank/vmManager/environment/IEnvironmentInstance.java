package com.intuit.tank.vmManager.environment;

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

import java.util.List;
import java.util.Optional;

import com.intuit.tank.vm.api.enumerated.VMImageType;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.vmManager.VMInformation;
import com.intuit.tank.vm.vmManager.VMRequest;

/**
 * IEnvironmentInstance Represents an environment to create or act upon in the cloud. TODO: This interface uses mixed
 * metaphors. for some operations (kill, create) it expects to be configured with the infor for create or kill and all
 * others acts like a dao class.
 * 
 * @author dangleton
 * 
 */
public interface IEnvironmentInstance {

    /**
     * Start the VMs that this instance is configured for.
     *
     * @param request
     *          request of instances to create
     * @return list of VmInformation objects
     */
    public List<VMInformation> create(VMRequest request);

    /**
     * Terminate the Vms this instance is configured for.
     *
     * @param request
     *          request of instances to kill
     */
    public void kill(VMRequest request);

    /**
     * Describe The instances specified.
     * 
     * @param instanceIds
     *            the instanceIds to describe
     * @return list of VmInformation objects
     */
    public List<VMInformation> describeInstances(List<String> instanceIds);

    /**
     * Finds instances of the specified type that are currently running.
     * 
     * @param region
     *            the region to check.
     * @param type
     *            the type of instance
     * @return list of VmInformation objects matching the criteria
     */
    public List<VMInformation> findInstancesOfType(VMRegion region, VMImageType type);

    /**
     * Finds the running agents this controller launched, for re-adoption after a controller restart. Each result
     * carries its job id and launch time.
     *
     * @param controllerName
     *            the controller's instance name, as tagged on the agents it launches
     * @return the running agents launched by this controller
     */
    public List<VMInformation> findRunningAgents(String controllerName);

    /**
     * Finds the host name to reach an instance on: its public DNS name if it has one, otherwise its private one.
     *
     * @param instanceId
     *            the instance to look up
     * @return the host name, or empty if the instance isn't in this environment
     */
    public Optional<String> findDNSName(String instanceId);

    /**
     * Reboot the specified vms.
     * 
     * @param vmInfos
     *            the vmInfos to reboot
     */
    public void reboot(List<VMInformation> vmInfos);

    /**
     * @param instanceIds
     *             the instance ids to kill
     */
    public void killInstances(List<String> instanceIds);

    /**
     * 
     * @param instanceIds
     *            the instance ids to stop
     */
    public void stopInstances(List<String> instanceIds);
}
