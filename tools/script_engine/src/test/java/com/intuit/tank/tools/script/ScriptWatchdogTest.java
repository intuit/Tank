package com.intuit.tank.tools.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import javax.script.Bindings;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptException;
import javax.script.SimpleScriptContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ScriptWatchdogTest {

    private final StringOutputLogger output = new StringOutputLogger();
    private String previousTimeout;
    private boolean timeoutChanged;

    @AfterEach
    void restoreProperty() {
        if (!timeoutChanged) {
            return;
        }
        if (previousTimeout == null) {
            System.clearProperty(JsEngineFactory.TIMEOUT_PROPERTY);
        } else {
            System.setProperty(JsEngineFactory.TIMEOUT_PROPERTY, previousTimeout);
        }
    }

    private void setTimeoutProperty(String value) {
        // remember what was there before the test, not what the test itself set a moment ago
        if (!timeoutChanged) {
            previousTimeout = System.getProperty(JsEngineFactory.TIMEOUT_PROPERTY);
            timeoutChanged = true;
        }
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

    /**
     * GraalJS creates an engine's context on first use, without synchronization. A limit that ran out while the
     * script thread was still creating it had the watchdog thread create and cancel a second context, leaving the
     * script to run for ever. Here the creation is slowed past the limit through the script context's reader,
     * which GraalJS reads while it creates the context.
     */
    @Test
    void aLimitShorterThanTheContextTakesToCreateStillStopsTheScript() throws Exception {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        List<String> createdOn = new CopyOnWriteArrayList<>();
        SimpleScriptContext slow = new SimpleScriptContext() {
            @Override
            public Reader getReader() {
                createdOn.add(Thread.currentThread().getName());
                try {
                    Thread.sleep(400);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.getReader();
            }
        };
        Bindings bindings = engine.getContext().getBindings(ScriptContext.ENGINE_SCOPE);
        Field scriptContext = bindings.getClass().getDeclaredField("engineScriptContext");
        scriptContext.setAccessible(true);
        scriptContext.set(bindings, slow);

        // on its own thread, so a script that is not stopped fails the test rather than hanging the build
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread script = new Thread(() -> {
            try {
                new ScriptRunner().runScript("loop.js", "while (true) {}", engine, Map.of(), output, 100);
            } catch (Throwable t) {
                thrown.set(t);
            }
        }, "script-thread");
        script.setDaemon(true);
        script.start();
        script.join(10_000);

        assertFalse(script.isAlive(), "the script is still running");
        assertTrue(thrown.get() instanceof ScriptTimeoutException, String.valueOf(thrown.get()));
        assertEquals(List.of("script-thread"), createdOn, "only the thread that runs the script creates its context");
        JsEngineFactory.close(engine);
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
