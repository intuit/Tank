package com.intuit.tank.tools.script;

import com.intuit.tank.script.models.ScriptStepTO;
import com.intuit.tank.script.models.ScriptTO;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;

import javax.script.ScriptEngine;
import javax.script.ScriptException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for ScriptRunner using GraalVM JS engine (JSR-223).
 */
class ScriptRunnerTest {

    private ScriptEngine jsEngine() {
        ScriptEngine engine = JsEngineFactory.createJsEngine();
        assertNotNull(engine, "GraalVM JS ScriptEngine must be present on classpath");
        return engine;
    }

    @Test
    void testEngineIsGraalJS() {
        ScriptEngine engine = jsEngine();
        String engineName = engine.getFactory().getEngineName();
        assertTrue(engineName.contains("Graal") || engineName.contains("GraalVM"),
                "Expected GraalVM engine but got: " + engineName);
    }

    @Test
    void testRunSimpleScript() throws ScriptException {
        ScriptRunner runner = new ScriptRunner();
        String script = "ioBean.setOutput('result', 'hello');";
        Map<String, Object> inputs = new HashMap<>();
        StringOutputLogger logger = new StringOutputLogger();

        ScriptIOBean result = runner.runScript("test", script, jsEngine(), inputs, logger);

        assertEquals("hello", result.getOutput("result"));
    }

    @Test
    void testRunComplexScript() throws ScriptException, IOException {
        ScriptRunner runner = new ScriptRunner();
        String script = IOUtils.toString(Objects.requireNonNull(
                getClass().getResourceAsStream("/scriptFilter.js")), StandardCharsets.UTF_8);
        ScriptTO scriptTO = ScriptTO.builder()
                .withName("test-script")
                .withProductName("test-product")
                .withSteps(List.of(ScriptStepTO.builder().build()))
                .build();
        Map<String, Object> inputs = new HashMap<>();
        inputs.put("script", scriptTO);
        StringOutputLogger logger = new StringOutputLogger();

        runner.runScript("test", script, jsEngine(), inputs, logger);

        assertTrue(logger.getOutput().contains("Number of Steps: 1"));
    }

    @Test
    void testInputsAreAvailableInScript() throws ScriptException {
        ScriptRunner runner = new ScriptRunner();
        String script = "ioBean.setOutput('echo', ioBean.getInput('value'));";
        Map<String, Object> inputs = new HashMap<>();
        inputs.put("value", "tank-graalvm");
        StringOutputLogger logger = new StringOutputLogger();

        ScriptIOBean result = runner.runScript("echo-test", script, jsEngine(), inputs, logger);

        assertEquals("tank-graalvm", result.getOutput("echo"));
    }

    @Test
    void testScriptExceptionPropagated() {
        ScriptRunner runner = new ScriptRunner();
        String badScript = "this is not valid javascript }{";
        Map<String, Object> inputs = new HashMap<>();

        assertThrows(Exception.class,
                () -> runner.runScript("bad-script", badScript, jsEngine(), inputs, new NullOutputLogger()));
    }

    @Test
    void testRunScriptWithoutName() throws ScriptException {
        ScriptRunner runner = new ScriptRunner();
        String script = "ioBean.setOutput('x', 42);";
        Map<String, Object> inputs = new HashMap<>();

        ScriptIOBean result = runner.runScript(script, jsEngine(), inputs, new NullOutputLogger());

        assertEquals(42, ((Number) result.getOutput("x")).intValue());
    }

    @Test
    void testDebugOutputCaptured() throws ScriptException {
        ScriptRunner runner = new ScriptRunner();
        String script = "ioBean.setOutput('done', true);";
        Map<String, Object> inputs = new HashMap<>();
        StringOutputLogger logger = new StringOutputLogger();

        runner.runScript("debug-test", script, jsEngine(), inputs, logger);

        String output = logger.getOutput();
        assertFalse(output.isEmpty(), "Output logger should have been invoked");
        assertTrue(output.contains("Starting scriptEngine") || output.contains("Finished scriptEngine"));
    }

    @Test
    void testAllowedClassLookupPermitsTankPackages() {
        assertTrue(JsEngineFactory.isAllowedClass("com.intuit.tank.script.models.ScriptTO"));
        assertTrue(JsEngineFactory.isAllowedClass("com.intuit.tank.script.models.ScriptStepTO"));
        assertTrue(JsEngineFactory.isAllowedClass("com.intuit.tank.script.models.StepDataTO"));
    }

    @Test
    void testAllowedClassLookupPermitsCollectionsAndValueTypes() {
        assertTrue(JsEngineFactory.isAllowedClass("java.util.HashMap"));
        assertTrue(JsEngineFactory.isAllowedClass("java.util.List"));
        assertTrue(JsEngineFactory.isAllowedClass("java.util.ArrayList"));
        assertTrue(JsEngineFactory.isAllowedClass("java.util.UUID"));
    }

    @Test
    void testAllowedClassLookupBlocksRestOfJavaUtil() {
        assertFalse(JsEngineFactory.isAllowedClass("java.util.zip.ZipFile"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.jar.JarFile"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.logging.FileHandler"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.Timer"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.ServiceLoader"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.Scanner"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.concurrent.Executors"));
        assertFalse(JsEngineFactory.isAllowedClass("java.util.prefs.Preferences"));
    }

    @Test
    void testAllowedClassLookupBlocksDangerousClasses() {
        assertFalse(JsEngineFactory.isAllowedClass("java.lang.Runtime"));
        assertFalse(JsEngineFactory.isAllowedClass("java.lang.ProcessBuilder"));
        assertFalse(JsEngineFactory.isAllowedClass("java.io.File"));
        assertFalse(JsEngineFactory.isAllowedClass("java.net.URL"));
    }

    @Test
    void testNewEnginePerCall() {
        ScriptEngine first = JsEngineFactory.createJsEngine();
        ScriptEngine second = JsEngineFactory.createJsEngine();
        assertNotSame(first, second, "Each call should return a fresh engine instance");
    }

    @Test
    void testClosedEngineLeavesSharedEngineUsable() throws Exception {
        ScriptEngine first = JsEngineFactory.createJsEngine();
        first.eval("var a = 1 + 1;");
        JsEngineFactory.close(first);
        JsEngineFactory.close(null);
        ScriptEngine second = JsEngineFactory.createJsEngine();
        assertEquals(3, ((Number) second.eval("1 + 2")).intValue());
        JsEngineFactory.close(second);
    }
}
