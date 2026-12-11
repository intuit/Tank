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
import java.util.Map;
import java.util.function.Function;

import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.settings.TankConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.vm.vmManager.VMKillRequest;

/**
 * Terminates the instances in a kill request, each in the region it was launched in.
 */
public class KillInstance implements Runnable {

    static Logger logger = LogManager.getLogger(KillInstance.class);

    private final VMKillRequest request;
    private final Function<String, VMRegion> regionLookup;

    public KillInstance(VMKillRequest request) {
        this(request, new RecordedRegionLookup());
    }

    KillInstance(VMKillRequest request, Function<String, VMRegion> regionLookup) {
        this.request = request;
        this.regionLookup = regionLookup;
    }

    @Override
    public void run() {
        List<String> instanceIds = request.getInstances();
        if (instanceIds == null || instanceIds.isEmpty()) {
            return;
        }
        try {
            Map<VMRegion, List<String>> byRegion = EnvironmentFactory.groupByRegion(instanceIds, regionLookup,
                    new TankConfig().getVmManagerConfig().getRegions());
            for (Map.Entry<VMRegion, List<String>> entry : byRegion.entrySet()) {
                EnvironmentFactory.forRegion(entry.getKey()).killInstances(entry.getValue());
            }
        } catch (Exception ex) {
            logger.error("Error killing instances {}: {}", instanceIds, ex.getMessage(), ex);
        }
    }
}
