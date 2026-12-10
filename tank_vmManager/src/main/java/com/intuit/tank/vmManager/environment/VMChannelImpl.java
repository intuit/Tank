/**
 * Copyright 2011 Intuit Inc. All Rights Reserved
 */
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

import jakarta.annotation.Nonnull;

import com.intuit.tank.vm.api.enumerated.VMImageType;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.settings.TankConfig;
import com.intuit.tank.vm.vmManager.VMChannel;
import com.intuit.tank.vm.vmManager.VMInformation;
import com.intuit.tank.vm.vmManager.VMInstanceRequest;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * CloudChannelImpl
 *
 * @author dangleton
 *
 */
public class VMChannelImpl implements VMChannel {

    private static final Logger LOG = LogManager.getLogger(VMChannelImpl.class);

    private final Function<String, VMRegion> regionLookup;

    public VMChannelImpl() {
        this(new RecordedRegionLookup());
    }

    /**
     * @param regionLookup
     *            returns the region an instance was launched in, or null if it isn't known
     */
    VMChannelImpl(Function<String, VMRegion> regionLookup) {
        this.regionLookup = regionLookup;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<VMInformation> findInstancesOfType(VMRegion region, VMImageType type) {
        LOG.debug("Finding instances of type: {} in region: {}", type, region);
        try {
            List<VMInformation> instances = EnvironmentFactory.forRegion(region).findInstancesOfType(region, type);
            LOG.debug("Found {} instances of type: {} in region: {}", instances.size(), type, region);
            return instances;
        } catch (Exception e) {
            LOG.error("Error finding instances of type: {} in region: {}", type, region, e);
            return List.of();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void terminateInstances(@Nonnull List<String> instanceIds) {
        LOG.debug("Terminating instances: {}", instanceIds);
        try {
            for (Map.Entry<VMRegion, List<String>> entry : byRegion(instanceIds).entrySet()) {
                LOG.debug("Terminating instances {} in region: {}", entry.getValue(), entry.getKey());
                EnvironmentFactory.forRegion(entry.getKey()).killInstances(entry.getValue());
            }
            LOG.info("Finished terminating instances: {}", instanceIds);
        } catch (Exception e) {
            LOG.error("Error terminating instances: {}", instanceIds, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void stopInstances(@Nonnull List<String> instanceIds) {
        LOG.debug("Stopping instances: {}", instanceIds);
        try {
            for (Map.Entry<VMRegion, List<String>> entry : byRegion(instanceIds).entrySet()) {
                LOG.debug("Stopping instances {} in region: {}", entry.getValue(), entry.getKey());
                EnvironmentFactory.forRegion(entry.getKey()).stopInstances(entry.getValue());
            }
            LOG.debug("Finished stopping instances: {}", instanceIds);
        } catch (Exception e) {
            LOG.error("Error stopping instances: {}", instanceIds, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<VMInformation> startInstances(@Nonnull VMInstanceRequest request) {
        LOG.debug("Starting instances with request: {}", request);
        try {
            List<VMInformation> instances = EnvironmentFactory.forRegion(request.getRegion()).create(request);
            LOG.debug("Started {} instances with request: {}", instances.size(), request);
            return instances;
        } catch (Exception e) {
            LOG.error("Error starting instances with request: {}", request, e);
            return List.of();
        }
    }

    private Map<VMRegion, List<String>> byRegion(List<String> instanceIds) {
        return EnvironmentFactory.groupByRegion(instanceIds, regionLookup,
                new TankConfig().getVmManagerConfig().getRegions());
    }

}
