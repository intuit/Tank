package com.intuit.tank.tools.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import javax.script.ScriptEngine;
import javax.script.ScriptException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * GraalJS refuses to pass a JS number or boolean to a Java {@code String} parameter, which Nashorn allowed.
 * These tests keep that Nashorn behavior in place for the engines {@link JsEngineFactory} creates. They use
 * {@code ioBean.println(String)}, which is part of the documented API, as the String parameter.
 */
class JsEngineFactoryTest {

    private ScriptEngine engine;
    private StringOutputLogger output;

    @BeforeEach
    void setUp() {
        engine = JsEngineFactory.createJsEngine();
        output = new StringOutputLogger();
        engine.put("ioBean", new ScriptIOBean(Map.of(), output));
    }

    @AfterEach
    void tearDown() {
        JsEngineFactory.close(engine);
    }

    /** Runs the script and returns what the last {@code ioBean.println} wrote. */
    private String printed(String js) throws ScriptException {
        engine.eval(js);
        String[] lines = output.getOutput().trim().split("\\R");
        return lines[lines.length - 1].trim();
    }

    @Test
    void numberCanBePassedAsString() throws ScriptException {
        assertEquals("11431", printed("ioBean.println(13431 - 2000);"));
    }

    @Test
    void decimalAndWholeDoublesAreFormattedLikeJavaScript() throws ScriptException {
        assertEquals("0.5", printed("ioBean.println(0.5);"));
        assertEquals("2", printed("ioBean.println(2.0);"));
        assertEquals("1000000000000000000000", printed("ioBean.println(1e21);"));
        assertEquals("-0.25", printed("ioBean.println(-0.25);"));
    }

    @Test
    void nanAndInfinityAreFormattedLikeJavaScript() throws ScriptException {
        assertEquals("NaN", printed("ioBean.println(NaN);"));
        assertEquals("Infinity", printed("ioBean.println(Infinity);"));
        assertEquals("-Infinity", printed("ioBean.println(-Infinity);"));
    }

    @Test
    void booleanCanBePassedAsString() throws ScriptException {
        assertEquals("true", printed("ioBean.println(true);"));
    }

    @Test
    void stringsAreUnchanged() throws ScriptException {
        assertEquals("v", printed("ioBean.println('v');"));
    }

    @Test
    void numericOverloadStillWinsOverStringCoercion() throws ScriptException {
        // java.util.Date has both Date(long) and Date(String); a number must reach the long one
        engine.eval("var d = new (Java.type('java.util.Date'))(5);");
        assertEquals(5L, engine.eval("d.getTime()"));
    }

    @Test
    void otherTypesAreStillRejectedForStringParameters() {
        assertThrows(ScriptException.class, () -> engine.eval("ioBean.println({a: 1});"));
    }
}
