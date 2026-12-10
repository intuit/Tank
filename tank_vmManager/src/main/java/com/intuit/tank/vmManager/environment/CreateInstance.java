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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.vm.vmManager.VMTracker;
import com.intuit.tank.vm.vmManager.models.CloudVmStatus;
import com.intuit.tank.vm.vmManager.models.VMStatus;
import com.intuit.tank.vm.vmManager.models.ValidationStatus;
import com.intuit.tank.dao.VMImageDao;
import com.intuit.tank.vm.api.enumerated.JobStatus;
import com.intuit.tank.vm.api.enumerated.VMImageType;
import com.intuit.tank.vm.vmManager.VMInformation;
import com.intuit.tank.vm.vmManager.VMInstanceRequest;

public class CreateInstance implements Runnable {

    static Logger logger = LogManager.getLogger(CreateInstance.class);

    private VMInstanceRequest request = null;

    private VMTracker vmTracker;

    public CreateInstance(VMInstanceRequest request, VMTracker vmTracker) {
        this.request = request;
        this.vmTracker = vmTracker;
    }

    @Override
    public void run() {
        IEnvironmentInstance environment = this.getEnvironment();
        if (environment == null) {
            return;
        }
        List<VMInformation> vmInfo = environment.create(request);

        logger.info("Created " + vmInfo.size() + " agent instances in " + request.getRegion());
        VMImageDao dao = new VMImageDao();
        // persist the VMImages to database:
        for (VMInformation info : vmInfo) {
            vmTracker.setStatus(createCloudStatus(request, info));
            dao.addImageFromInfo(request.getJobId(), info, request.getRegion());
        }
    }

    /**
     * @param req
     * @param info
     * @return
     */
    private CloudVmStatus createCloudStatus(VMInstanceRequest req, VMInformation info) {
        return new CloudVmStatus(info.getInstanceId(), req.getJobId(), "unknown", JobStatus.Starting,
                VMImageType.AGENT, req.getRegion(), info.getZone(), VMStatus.starting, new ValidationStatus(), 0, 0,
                null, null);
    }

    /**
     * @return the environment that manages agents in the request's region, or null if it can't be created
     */
    private IEnvironmentInstance getEnvironment() {
        try {
            return EnvironmentFactory.forRegion(request.getRegion());
        } catch (Exception ex) {
            logger.error(ex.getMessage());
            return null;
        }
    }
}
