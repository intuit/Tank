/**
 * Copyright 2011 Intuit Inc. All Rights Reserved
 */
package com.intuit.tank.tools.script;

/*
 * #%L
 * External Script Engine
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import javax.script.ScriptEngine;
import javax.script.ScriptException;

/**
 * ScriptRunner
 * 
 * @author dangleton
 * 
 */
public class ScriptRunner {

    /**
     * 
     */
    public ScriptRunner() {
        super();
    }

    /**
     * 
     * @param script
     * @param engine
     * @param inputs
     * @param output
     * @return
     * @throws ScriptException
     */
    public ScriptIOBean runScript(@Nonnull String script, @Nonnull ScriptEngine engine,
            @Nonnull Map<String, Object> inputs, OutputLogger output) throws ScriptException {
        return runScript(null, script, engine, inputs, output);
    }

    /**
     * Runs the script with the default time limit, {@link JsEngineFactory#defaultTimeoutMs()}.
     *
     * @param scriptName
     * @param script
     * @param engine
     * @param inputs
     * @param output
     * @return
     * @throws ScriptException
     *             if the script fails, or a {@link ScriptTimeoutException} if it is stopped for running too long
     */
    public ScriptIOBean runScript(@Nullable String scriptName, @Nonnull String script, @Nonnull ScriptEngine engine,
            @Nonnull Map<String, Object> inputs, OutputLogger output) throws ScriptException {
        return runScript(scriptName, script, engine, inputs, output, JsEngineFactory.defaultTimeoutMs());
    }

    /**
     * Runs the script and stops it if it is still running after {@code timeoutMs}.
     *
     * @param timeoutMs
     *            the longest the script may run; 0 for no limit
     * @throws ScriptTimeoutException
     *             if the script was stopped for running too long. The engine cannot be used again.
     */
    public ScriptIOBean runScript(@Nullable String scriptName, @Nonnull String script, @Nonnull ScriptEngine engine,
            @Nonnull Map<String, Object> inputs, OutputLogger output, long timeoutMs) throws ScriptException {
        ScriptIOBean ioBean = null;
        try (Reader reader = new StringReader(script);
                JsEngineFactory.Watchdog watchdog = JsEngineFactory.watch(engine, timeoutMs)) {
            try {
                ioBean = new ScriptIOBean(inputs, output);
                engine.put("ioBean", ioBean);
                ioBean.debug("Starting scriptEngine...");
                engine.eval(reader, engine.getContext());
                ioBean.debug("Finished scriptEngine...");
            } catch (ScriptException | RuntimeException e) {
                if (watchdog.fired()) {
                    throw new ScriptTimeoutException(scriptName, timeoutMs);
                }
                if (e instanceof ScriptException) {
                    ScriptException se = (ScriptException) e;
                    throw new ScriptException(se.getMessage(), scriptName, se.getLineNumber(), se.getColumnNumber());
                }
                throw e;
            }
            if (watchdog.fired()) {
                throw new ScriptTimeoutException(scriptName, timeoutMs);
            }
        } catch (IOException e) {
            throw new ScriptException(e.getMessage(), scriptName, 0, 0);
        }
        return ioBean;
    }

}
