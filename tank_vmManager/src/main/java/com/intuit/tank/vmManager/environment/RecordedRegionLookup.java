package com.intuit.tank.vmManager.environment;

/*
 * #%L
 * VmManager
 * %%
 * Copyright (C) 2011 - 2026 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.util.function.Function;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.dao.VMImageDao;
import com.intuit.tank.project.VMInstance;
import com.intuit.tank.vm.api.enumerated.VMRegion;

/**
 * Looks up the region an agent was launched in from the vm_instance table, which every launch records.
 * Returns null when the instance isn't recorded or the lookup fails, so callers fall back to every region.
 */
public class RecordedRegionLookup implements Function<String, VMRegion> {

    private static final Logger LOG = LogManager.getLogger(RecordedRegionLookup.class);

    @Override
    public VMRegion apply(String instanceId) {
        try {
            VMInstance instance = new VMImageDao().getImageByInstanceId(instanceId);
            return instance != null ? instance.getRegion() : null;
        } catch (Exception e) {
            LOG.warn("Could not look up the region of instance {}: {}", instanceId, e.getMessage());
            return null;
        }
    }
}
