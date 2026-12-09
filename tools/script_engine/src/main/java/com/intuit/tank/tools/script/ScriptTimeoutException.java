package com.intuit.tank.tools.script;

import javax.script.ScriptException;

/** A script was still running when its time limit ran out and was stopped. */
public class ScriptTimeoutException extends ScriptException {

    private static final long serialVersionUID = 1L;

    private final long timeoutMs;

    public ScriptTimeoutException(String scriptName, long timeoutMs) {
        super("Script " + (scriptName != null ? scriptName + " " : "") + "did not finish within " + timeoutMs
                + " ms and was stopped", scriptName, 0, 0);
        this.timeoutMs = timeoutMs;
    }

    /** @return the limit that was exceeded, in milliseconds */
    public long getTimeoutMs() {
        return timeoutMs;
    }
}
