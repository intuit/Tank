/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.tools.headless;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a headless run replays and how. Exactly one of projectId, scriptId and scriptFile is set.
 *
 * @param serviceUrl
 *            the Tank controller; the agent headers always come from it, and the script too unless scriptFile is set
 * @param token
 *            Tank API token
 * @param projectId
 *            replay the project's script with the project's variables
 * @param scriptId
 *            replay a saved script, with no project
 * @param scriptFile
 *            replay a harness XML file, as GET /v2/scripts/harness/download/{id} returns it
 * @param variables
 *            variables to add, or to set over the project's
 * @param stopAtStep
 *            1-based number of the last step to run, or null to run them all
 * @param allowUnfiltered
 *            run a script that fails the hostname replacement check, with a warning, instead of stopping
 */
public record HeadlessRunOptions(String serviceUrl, String token, Integer projectId, Integer scriptId, Path scriptFile,
        Map<String, String> variables, Integer stopAtStep, boolean allowUnfiltered) {

    public HeadlessRunOptions {
        variables = variables == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    /** The options the original command line had: a project, its own variables, every step, the hostname check on */
    public static HeadlessRunOptions forProject(String serviceUrl, int projectId, String token) {
        return new HeadlessRunOptions(serviceUrl, token, projectId, null, null, null, null, false);
    }

    /** @return "project", "script" or "file", for the report */
    public String sourceType() {
        if (projectId != null) {
            return "project";
        }
        return scriptId != null ? "script" : "file";
    }
}
