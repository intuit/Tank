package com.intuit.tank.tools.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import javax.script.ScriptEngine;
import javax.script.ScriptException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ScriptWatchdogTest {

    private final StringOutputLogger output = new StringOutputLogger();
    private String previousTimeout;

    @AfterEach
    void restoreProperty() {
        if (previousTimeout == null) {
            System.clearProperty(JsEngineFactory.TIMEOUT_PROPERTY);
        } else {
            System.setProperty(JsEngineFactory.TIMEOUT_PROPERTY, previousTimeout);
        }
    }

    private void setTimeoutProperty(String value) {
        previousTimeout = System.getProperty(JsEngineFactory.TIMEOUT_PROPERTY);
        System.setProperty(JsEngineFactory.TIMEOUT_PROPERTY, value);
    }

    @Test
    void runawayScriptIsStopped() {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        long start = System.nanoTime();
        ScriptTimeoutException e = assertThrows(ScriptTimeoutException.class, () -> new ScriptRunner()
                .runScript("loop.js", "ioBean.println('before'); while (true) {}", engine, Map.of(), output, 300));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        JsEngineFactory.close(engine);
        assertTrue(elapsedMs < 5_000, "stopped after " + elapsedMs + " ms");
        assertEquals(300, e.getTimeoutMs());
        assertTrue(e.getMessage().contains("loop.js"), e.getMessage());
        assertTrue(output.getOutput().contains("before"), "output before the stop is kept: " + output.getOutput());
    }

    @Test
    void slowComputationInsideNestedCallsIsStopped() {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        // exponential recursion: no loop statement for a simple check to hook into
        assertThrows(ScriptTimeoutException.class, () -> new ScriptRunner().runScript("fib.js",
                "function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); } fib(60)", engine, Map.of(), output, 300));
        JsEngineFactory.close(engine);
    }

    @Test
    void scriptThatFinishesInTimeIsNotAffected() throws ScriptException {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        new ScriptRunner().runScript("ok.js", "ioBean.println('done')", engine, Map.of(), output, 5_000);
        JsEngineFactory.close(engine);
        assertTrue(output.getOutput().contains("done"));
    }

    @Test
    void otherEnginesKeepWorkingAfterOneWasStopped() throws ScriptException {
        ScriptEngine stopped = JsEngineFactory.createJsEngine();
        assertThrows(ScriptTimeoutException.class,
                () -> new ScriptRunner().runScript("loop.js", "while (true) {}", stopped, Map.of(), output, 200));
        JsEngineFactory.close(stopped);

        ScriptEngine next = JsEngineFactory.createJsEngine();
        new ScriptRunner().runScript("ok.js", "ioBean.println('still works')", next, Map.of(), output, 5_000);
        JsEngineFactory.close(next);
        assertTrue(output.getOutput().contains("still works"));
    }

    @Test
    void scriptErrorsAreNotReportedAsTimeouts() {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        ScriptException e = assertThrows(ScriptException.class, () -> new ScriptRunner()
                .runScript("bad.js", "this is not javascript", engine, Map.of(), output, 5_000));
        JsEngineFactory.close(engine);
        assertFalse(e instanceof ScriptTimeoutException);
        assertEquals("bad.js", e.getFileName());
    }

    @Test
    void zeroMeansNoLimitAndNoWatchdog() throws ScriptException {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        try (JsEngineFactory.Watchdog watchdog = JsEngineFactory.watch(engine, 0)) {
            new ScriptRunner().runScript("ok.js", "ioBean.println('no limit')", engine, Map.of(), output, 0);
            assertFalse(watchdog.fired());
        }
        JsEngineFactory.close(engine);
    }

    @Test
    void defaultLimitComesFromTheSystemProperty() {
        System.clearProperty(JsEngineFactory.TIMEOUT_PROPERTY);
        assertEquals(JsEngineFactory.DEFAULT_TIMEOUT_MS, JsEngineFactory.defaultTimeoutMs());
        setTimeoutProperty("1500");
        assertEquals(1500, JsEngineFactory.defaultTimeoutMs());
        setTimeoutProperty("0");
        assertEquals(0, JsEngineFactory.defaultTimeoutMs());
        setTimeoutProperty("-5");
        assertEquals(0, JsEngineFactory.defaultTimeoutMs());
    }

    @Test
    void anUnreadableLimitFallsBackToTheDefaultNotToNoLimit() {
        setTimeoutProperty("soon");
        assertEquals(JsEngineFactory.DEFAULT_TIMEOUT_MS, JsEngineFactory.defaultTimeoutMs());
    }

    @Test
    void theDefaultLimitAppliesToTheShortRunScriptOverload() {
        setTimeoutProperty("300");
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        assertThrows(ScriptTimeoutException.class,
                () -> new ScriptRunner().runScript("loop.js", "while (true) {}", engine, Map.of(), output));
        JsEngineFactory.close(engine);
    }
}
