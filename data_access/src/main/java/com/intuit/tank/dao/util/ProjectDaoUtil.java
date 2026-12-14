/**
 * Copyright 2011 Intuit Inc. All Rights Reserved
 */
package com.intuit.tank.dao.util;

/*
 * #%L
 * Data Access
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
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;

import org.apache.commons.io.FileUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.vm.settings.TankConfig;

/**
 * ProjectServiceUtil
 * 
 * @author dangleton
 * 
 */
public class ProjectDaoUtil {

    private static final Logger LOG = LogManager.getLogger(ProjectDaoUtil.class);

    private ProjectDaoUtil() {

    }

    /**
     * @param jobId
     * @return
     */
    public static synchronized File getScriptFile(String jobId) {
        return createScriptFile(jobId);
    }

    /**
     * @param jobId
     * @return
     */
    private static File createScriptFile(String jobId) {
        String parent = new TankConfig().getTmpDir();
        File parentDir = new File(parent);
        if (!parentDir.exists()) {
            parentDir.mkdirs();
        }
        return new File(parentDir, jobId);
    }

    /**
     * Stores a job's harness script. The file is replaced in one move, so an agent downloading it while a running
     * job's script is reloaded gets the old file or the new one, never part of each.
     *
     * @param jobId
     * @param scriptString
     */
    public static void storeScriptFile(String jobId, String scriptString) {
        try {
            File file = createScriptFile(jobId);
            File part = new File(file.getParentFile(), file.getName() + ".part");
            FileUtils.writeStringToFile(part, scriptString, StandardCharsets.UTF_8);
            try {
                Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOG.error("Erorr writing file: " + e, e);
            throw new RuntimeException(e);
        }
    }
}
