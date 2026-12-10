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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import jakarta.annotation.Nonnull;

import com.intuit.tank.vm.api.enumerated.VMProvider;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vmManager.environment.amazon.AmazonInstance;

/**
 * Picks the cloud environment that manages agents in a region. Every caller that launches, kills or looks up
 * agents goes through here instead of constructing a provider class, so a new cloud only has to be added once.
 */
public final class EnvironmentFactory {

    private EnvironmentFactory() {
    }

    /**
     * @return the cloud that hosts agents in this region
     */
    @Nonnull
    public static VMProvider providerFor(@Nonnull VMRegion region) {
        // Every region is an AWS region today; GCP regions will carry their own provider
        return VMProvider.Amazon;
    }

    /**
     * @return the environment that manages agents in this region
     */
    @Nonnull
    public static IEnvironmentInstance forRegion(@Nonnull VMRegion region) {
        return switch (providerFor(region)) {
            case Amazon -> new AmazonInstance(region);
            case Pharos -> throw new UnsupportedOperationException("No environment for provider " + VMProvider.Pharos);
        };
    }

    /**
     * Groups instance ids by the region each one runs in, so a kill or stop goes only to the cloud and region that
     * holds the instance. An id whose region is unknown is sent to every region, which is how every id was handled
     * before; the providers ignore ids that aren't theirs.
     *
     * @param instanceIds
     *            the ids to group
     * @param regionLookup
     *            returns the region an instance was launched in, or null if it isn't known
     * @param allRegions
     *            the configured regions, used for ids with no known region
     * @return the ids to act on in each region, in the order of {@code allRegions} for unknown ids
     */
    @Nonnull
    public static Map<VMRegion, List<String>> groupByRegion(@Nonnull Collection<String> instanceIds,
            @Nonnull Function<String, VMRegion> regionLookup, @Nonnull Collection<VMRegion> allRegions) {
        Map<VMRegion, List<String>> byRegion = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        for (String instanceId : instanceIds) {
            VMRegion region = lookup(regionLookup, instanceId);
            if (region == null || region == VMRegion.STANDALONE) {
                unknown.add(instanceId);
            } else {
                byRegion.computeIfAbsent(region, r -> new ArrayList<>()).add(instanceId);
            }
        }
        if (!unknown.isEmpty()) {
            for (VMRegion region : allRegions) {
                byRegion.computeIfAbsent(region, r -> new ArrayList<>()).addAll(unknown);
            }
        }
        return byRegion;
    }

    private static VMRegion lookup(Function<String, VMRegion> regionLookup, String instanceId) {
        try {
            return regionLookup.apply(instanceId);
        } catch (RuntimeException e) {
            // A failed lookup only means the id falls back to every region
            return null;
        }
    }
}
