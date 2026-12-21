package com.intuit.tank.harness;

/*
 * #%L
 * Intuit Tank Agent (apiharness)
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.data.HDTestPlan;
import com.intuit.tank.harness.data.HDWorkload;
import com.intuit.tank.harness.parsers.WorkloadParser;

public class TestPlanSingleton {
    private static final Logger LOG = LogManager.getLogger(TestPlanSingleton.class);

    static private TestPlanSingleton instance = null;
    // swapped by a script reload while starter threads read it
    private volatile List<HDWorkload> workloads;

    public static TestPlanSingleton getInstance() {
        if (null == instance) {
            instance = new TestPlanSingleton();
        }
        return instance;
    }

    private TestPlanSingleton() {
        workloads = new ArrayList<HDWorkload>();
    }

    public void setTestPlans(String plans) {

        workloads = Arrays.stream(plans.split(","))
                .map(File::new)
                .filter(File::exists)
                .map(xml -> new WorkloadParser(xml).getWorkload())
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    public void setTestPlanXML(String testPlanXml) {
        workloads = Collections.singletonList(new WorkloadParser(testPlanXml).getWorkload());
    }

    public void setTestPlan(HDWorkload workload) {
        this.workloads = Collections.singletonList(workload);
    }

    public List<HDWorkload> getTestPlans() {
        return workloads;
    }

    /**
     * Replaces the running script with a new version of it. Users that are already running keep the plan they
     * started with; users started afterwards get the new one.
     *
     * @param testPlanXml
     *            the new harness script
     * @throws IllegalStateException
     *             if no script is loaded
     * @throws IllegalArgumentException
     *             if the new script's test plans do not line up with the running ones
     */
    public synchronized void reloadTestPlanXML(String testPlanXml) {
        List<HDWorkload> current = workloads;
        if (current.isEmpty()) {
            throw new IllegalStateException("No script is loaded");
        }
        HDWorkload replacement = new WorkloadParser(testPlanXml).getWorkload();
        if (replacement == null) {
            throw new IllegalArgumentException("The new script is empty");
        }
        String difference = current.get(0).layoutDifference(replacement);
        if (difference != null) {
            throw new IllegalArgumentException("The new script does not fit the running test: " + difference);
        }
        // runConcurrentTestPlans does this for the first script; the starters skip it for later ones
        replacement.getPlans().forEach(plan -> plan.setVariables(replacement.getVariables()));
        workloads = Collections.singletonList(replacement);
        LOG.info("Reloaded script for workload {}", replacement.getName());
    }

    /**
     * @param index
     *            the plan's position in the workload
     * @param started
     *            the plan the test started with at that position
     * @return the plan now at that position, which a reload may have replaced since the test started; the plan the
     *         test started with if the workload has been taken away since
     */
    public HDTestPlan getPlan(int index, HDTestPlan started) {
        List<HDWorkload> current = workloads;
        if (current.isEmpty() || index >= current.get(0).getPlans().size()) {
            return started;
        }
        return current.get(0).getPlans().get(index);
    }

    /**
     * @param index
     *            the plan's position in the workload
     * @return the plan now at that position
     */
    public HDTestPlan getPlan(int index) {
        return workloads.get(0).getPlans().get(index);
    }
}
