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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.reporting.api.TPSInfoContainer;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The class <code>TPSMonitorTest</code> contains tests for the class <code>{@link TPSMonitor}</code>.
 * 
 * @generatedBy CodePro at 9/15/14 4:03 PM
 */
public class TPSMonitorTest {
    /**
     * Run the TPSMonitor(int) constructor test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/15/14 4:03 PM
     */
    @Test
    public void testTPSMonitor_1()
            throws Exception {
        int period = 15;

        TPSMonitor result = new TPSMonitor(period);

        assertNotNull(result);
    }

    /**
     * Run the void addToMap(String,BaseRequest) method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/15/14 4:03 PM
     */
    @Test
    public void testAddToMap_1()
            throws Exception {
        TPSMonitor fixture = new TPSMonitor(1);
        String loggingKey = "Test";
        BaseRequest req = new MockRequest();
        fixture.addToMap(loggingKey, req);
        Thread.sleep(1000);
        TPSInfoContainer tpsInfo = fixture.getTPSInfo();
        int totalTps = tpsInfo.getTotalTps();
        System.out.println(totalTps);
        assertEquals(1, totalTps);
    }

    /**
     * Run the boolean isEnabled() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/15/14 4:03 PM
     */
    @Test
    public void testIsEnabled_1()
            throws Exception {
        TPSMonitor fixture = new TPSMonitor(1);

        boolean result = fixture.isEnabled();

        assertTrue(result);
    }

    /**
     * Run the boolean isEnabled() method test.
     * 
     * @throws Exception
     * 
     * @generatedBy CodePro at 9/15/14 4:03 PM
     */
    @Test
    public void testIsEnabled_2()
            throws Exception {
        TPSMonitor fixture = new TPSMonitor(0);

        boolean result = fixture.isEnabled();

        assertFalse(result);
    }

    /**
     * Each test plan's starter thread and the status monitor all ask for the TPS info, and every call that finds aged
     * counters appends to the monitor's list. That used to throw ConcurrentModificationException from the container's
     * constructor, which killed the calling starter thread.
     */
    @Test
    public void testGetTPSInfo_ConcurrentCallers_DoNotFail() throws Exception {
        TPSMonitor fixture = new TPSMonitor(1);
        BaseRequest aged = mock(BaseRequest.class);
        when(aged.getTimeStamp()).thenReturn(new Date(System.currentTimeMillis() - 60_000));
        int callers = 6;
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();
        AtomicBoolean seenInfo = new AtomicBoolean();
        List<Thread> threads = new java.util.ArrayList<>();
        for (int c = 0; c < callers; c++) {
            Thread t = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < 300; i++) {
                        fixture.addToMap("key", aged);
                        TPSInfoContainer info = fixture.getTPSInfo();
                        if (info != null && info.getTotalTps() > 0) {
                            seenInfo.set(true);
                        }
                    }
                } catch (Throwable e) {
                    failures.add(e);
                }
            });
            t.start();
            threads.add(t);
        }
        start.countDown();
        for (Thread t : threads) {
            t.join(30_000);
        }
        assertTrue(failures.isEmpty(), "getTPSInfo failed concurrently: " + failures);
        assertTrue(seenInfo.get(), "the callers never saw any TPS data, so nothing was exercised");
    }
}
