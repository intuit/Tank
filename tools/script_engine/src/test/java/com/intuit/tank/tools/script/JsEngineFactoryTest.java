package com.intuit.tank.tools.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import javax.script.ScriptEngine;
import javax.script.ScriptException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JsEngineFactoryTest {

    public static class Sink {
        String last;
        String picked;

        public void set(String key, String value) {
            last = key + "=" + value;
        }

        public void pick(String value) {
            picked = "string:" + value;
        }

        public void pick(int value) {
            picked = "int:" + value;
        }
    }

    private ScriptEngine engine;
    private Sink sink;

    @BeforeEach
    void setUp() {
        engine = JsEngineFactory.createJsEngine();
        sink = new Sink();
        engine.put("sink", sink);
    }

    @AfterEach
    void tearDown() {
        JsEngineFactory.close(engine);
    }

    @Test
    void numberCanBePassedAsString() throws ScriptException {
        engine.eval("sink.set('minTime', 13431 - 2000);");
        assertEquals("minTime=11431", sink.last);
    }

    @Test
    void decimalAndWholeDoublesAreFormattedLikeJavaScript() throws ScriptException {
        engine.eval("sink.set('a', 0.5);");
        assertEquals("a=0.5", sink.last);
        engine.eval("sink.set('b', 2.0);");
        assertEquals("b=2", sink.last);
        engine.eval("sink.set('c', 1e21);");
        assertEquals("c=1000000000000000000000", sink.last);
        engine.eval("sink.set('d', -0.25);");
        assertEquals("d=-0.25", sink.last);
    }

    @Test
    void nanAndInfinityAreFormattedLikeJavaScript() throws ScriptException {
        engine.eval("sink.set('n', NaN);");
        assertEquals("n=NaN", sink.last);
        engine.eval("sink.set('p', Infinity);");
        assertEquals("p=Infinity", sink.last);
        engine.eval("sink.set('m', -Infinity);");
        assertEquals("m=-Infinity", sink.last);
    }

    @Test
    void booleanCanBePassedAsString() throws ScriptException {
        engine.eval("sink.set('flag', true);");
        assertEquals("flag=true", sink.last);
    }

    @Test
    void stringsAreUnchanged() throws ScriptException {
        engine.eval("sink.set('k', 'v');");
        assertEquals("k=v", sink.last);
    }

    @Test
    void numericOverloadStillWinsOverStringCoercion() throws ScriptException {
        engine.eval("sink.pick(5);");
        assertEquals("int:5", sink.picked);
        engine.eval("sink.pick('5');");
        assertEquals("string:5", sink.picked);
    }

    @Test
    void otherTypesAreStillRejectedForStringParameters() {
        assertThrows(ScriptException.class, () -> engine.eval("sink.set('k', {a: 1});"));
    }
}
