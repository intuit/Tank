package com.intuit.tank.harness.data;

/*
 * #%L
 * Harness Data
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

import com.intuit.tank.test.JaxbUtil;
import com.intuit.tank.test.TestGroups;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class HDWorkloadTest {

    private static HDWorkload workload(String client, HDTestPlan... plans) {
        HDWorkload workload = new HDWorkload();
        workload.setTankHttpClientClass(client);
        workload.getPlans().addAll(List.of(plans));
        return workload;
    }

    private static HDTestPlan plan(String name, int percentage, int groups) {
        HDTestPlan plan = new HDTestPlan(name, percentage, new java.util.ArrayList<>());
        for (int i = 0; i < groups; i++) {
            plan.getGroup().add(new HDScriptGroup());
        }
        return plan;
    }

    @Test
    public void testLayoutDifferenceIgnoresWhatThePlansRun() {
        HDWorkload running = workload("client", plan("Main", 70, 1), plan("Admin", 30, 1));
        HDWorkload replacement = workload("client", plan("Main", 70, 4), plan("Admin", 30, 0));

        assertNull(running.layoutDifference(replacement));
    }

    @Test
    public void testLayoutDifferenceNamesWhatChanged() {
        HDWorkload running = workload("client", plan("Main", 70, 1), plan("Admin", 30, 1));

        assertEquals("the number of test plans changed from 2 to 1",
                running.layoutDifference(workload("client", plan("Main", 70, 1))));
        assertEquals("test plan 2 changed from 'Admin' to 'Ops'",
                running.layoutDifference(workload("client", plan("Main", 70, 1), plan("Ops", 30, 1))));
        // the same plans in another order would put users on the wrong plan
        assertEquals("test plan 1 changed from 'Main' to 'Admin'",
                running.layoutDifference(workload("client", plan("Admin", 30, 1), plan("Main", 70, 1))));
        assertEquals("test plan 'Main' changed from 70% to 60% of the users",
                running.layoutDifference(workload("client", plan("Main", 60, 1), plan("Admin", 40, 1))));
        assertEquals("the HTTP client changed from client to other",
                running.layoutDifference(workload("other", plan("Main", 70, 1), plan("Admin", 30, 1))));
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void test() throws Exception {
        HDWorkload workload = new HDWorkload();
        workload.setName("Test Workload");
        workload.setDescription("Desc of TestWorkload");
        List<HDTestPlan> plans = workload.getPlans();
        plans.add(getTestPlan(1, 50));
        plans.add(getTestPlan(2, 50));
        String marshall = JaxbUtil.marshall(workload);
        assertNotNull(marshall);
        System.out.println(marshall);
        HDWorkload unmarshall = JaxbUtil.unmarshall(marshall, HDWorkload.class);
        assertEquals(workload, unmarshall);

    }

    private HDTestPlan getTestPlan(int i, int userPercent) {
        HDTestPlan plan = new HDTestPlan();
        plan.setTestPlanName("Test Plan " + i);
        plan.setUserPercentage(userPercent);
        return plan;
    }

    /**
     * Run the HDWorkload() constructor test.
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testHDWorkload_1()
            throws Exception {
        HDWorkload result = new HDWorkload();
        assertNotNull(result);
    }

    /**
     * Run the boolean equals(Object) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testEquals_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        Object obj = new Object();

        boolean result = fixture.equals(obj);

        assertFalse(result);
    }

    /**
     * Run the boolean equals(Object) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testEquals_2()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        HDWorkload obj = new HDWorkload();
        obj.setName("");
        obj.setDescription("");

        boolean result = fixture.equals(obj);

        assertTrue(result);
    }

    /**
     * Run the boolean equals(Object) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testEquals_3()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        HDWorkload obj = new HDWorkload();
        obj.setName("");
        obj.setDescription("");

        boolean result = fixture.equals(obj);

        assertTrue(result);
    }

    /**
     * Run the String getDescription() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testGetDescription_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");

        String result = fixture.getDescription();

        assertEquals("", result);
    }

    /**
     * Run the String getName() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testGetName_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");

        String result = fixture.getName();

        assertEquals("", result);
    }

    /**
     * Run the List<HDTestPlan> getPlans() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testGetPlans_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");

        List<HDTestPlan> result = fixture.getPlans();

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the HDTestVariables getVariables() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testGetVariables_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");

        HDTestVariables result = fixture.getVariables();

        assertNotNull(result);
        assertFalse(result.isAllowOverride());
    }

    /**
     * Run the int hashCode() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testHashCode_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");

        int result = fixture.hashCode();

        assertEquals(861102, result);
    }

    /**
     * Run the void setDescription(String) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testSetDescription_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        String desc = "";

        fixture.setDescription(desc);

    }

    /**
     * Run the void setName(String) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testSetName_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        String name = "";

        fixture.setName(name);

    }

    /**
     * Run the void setVariables(HDTestVariables) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/10/14 9:36 AM
     */
    @Test
    public void testSetVariables_1()
            throws Exception {
        HDWorkload fixture = new HDWorkload();
        fixture.setVariables(new HDTestVariables());
        fixture.setName("");
        fixture.setDescription("");
        HDTestVariables variables = new HDTestVariables();

        fixture.setVariables(variables);

    }
}
