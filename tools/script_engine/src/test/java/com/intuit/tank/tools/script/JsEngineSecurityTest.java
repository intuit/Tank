package com.intuit.tank.tools.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.script.ScriptEngine;
import javax.script.ScriptException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.intuit.tank.script.models.ScriptStepTO;
import com.intuit.tank.script.models.ScriptTO;

/**
 * What a script can and cannot do on the engine the agent and the controller filters run on: it can call the
 * documented members listed in {@link ScriptHostApi} and nothing else.
 */
class JsEngineSecurityTest {

    /** Stands in for any object that is not part of the documented API. */
    public static class Scoped {
        public String name() {
            return "scoped";
        }
    }

    private ScriptEngine engine;

    @BeforeEach
    void setUp() {
        engine = JsEngineFactory.createJsEngine();
        engine.put("scoped", new Scoped());
    }

    @AfterEach
    void tearDown() {
        JsEngineFactory.close(engine);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "scoped.getClass().getClassLoader().loadClass('java.lang.Runtime')",
            "scoped.getClass().getClassLoader()",
            "scoped.getClass().forName('java.lang.Runtime')",
            "scoped.getClass().getModule()",
            "scoped.getClass().getMethods()",
            "scoped.getClass().getDeclaredFields()",
            "scoped.getClass().getConstructors()",
            "scoped.getClass().getClassLoader().loadClass('java.lang.Runtime').getMethod('getRuntime').invoke(null)"
    })
    void reflectionThroughObjectsInScopeIsBlocked(String script) {
        assertThrows(ScriptException.class, () -> engine.eval(script));
    }

    @Test
    void objectsOutsideTheDocumentedApiHaveNoCallableMembers() {
        assertThrows(ScriptException.class, () -> engine.eval("scoped.name()"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "java.lang.Runtime", "java.lang.ProcessBuilder", "java.lang.System", "java.lang.Thread",
            "java.lang.Class", "java.lang.ClassLoader", "java.io.File", "java.io.FileInputStream",
            "java.net.URL", "java.net.Socket", "java.nio.file.Files",
            "java.util.zip.ZipFile", "java.util.jar.JarFile", "java.util.logging.FileHandler",
            "java.util.Timer", "java.util.ServiceLoader", "java.util.Scanner",
            "java.util.concurrent.Executors", "java.util.concurrent.ForkJoinPool", "java.util.prefs.Preferences"
    })
    void javaTypeOfDangerousClassesIsBlocked(String className) {
        assertThrows(ScriptException.class, () -> engine.eval("Java.type('" + className + "')"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "new Packages.java.io.File('/tmp')",
            "new Packages.java.util.Timer()",
            "java.lang.Runtime.getRuntime()",
            "new java.io.File('/tmp')",
            "new java.util.zip.ZipFile('/tmp/x.zip')"
    })
    void packageGlobalsCannotReachBlockedClasses(String script) {
        assertThrows(ScriptException.class, () -> engine.eval(script));
    }

    @ParameterizedTest
    @ValueSource(strings = {"load('/etc/hosts')", "readFile('/etc/hosts')", "read('/etc/hosts')"})
    void fileAccessIsBlocked(String script) {
        assertThrows(ScriptException.class, () -> engine.eval(script));
    }

    @Test
    void guestCannotCreateThreadsOrReadEnvironment() {
        assertThrows(ScriptException.class, () -> engine.eval("new (Java.type('java.lang.Thread'))(function () {})"));
        assertThrows(ScriptException.class, () -> engine.eval("java.lang.System.getenv('HOME')"));
    }

    @Test
    void documentedIoBeanMethodsWork() throws ScriptException {
        StringOutputLogger output = new StringOutputLogger();
        new ScriptRunner().runScript("t", """
                ioBean.println('line'); ioBean.print('part'); ioBean.debug('d'); ioBean.error('e');
                ioBean.setOutput('action', 'abortScript');
                var echoed = ioBean.getOutput('action');
                if (ioBean.getInput('answer') != 42) { throw new Error('input'); }
                if (echoed != 'abortScript') { throw new Error('output'); }
                """, engine, Map.of("answer", 42), output);
        assertTrue(output.getOutput().contains("line"), output.getOutput());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ioBean.getOutputs()",
            "ioBean.getClass()",
            "ioBean.getInput('answer').getClass()",
            "new (Java.type('java.util.ArrayList'))().getClass()",
            "new (Java.type('java.util.ArrayList'))().stream().map(function (x) { return x; })",
            "new (Java.type('java.util.ArrayList'))().hashCode().getClass()",
            "Java.type('java.util.UUID').class.getClassLoader()",
            "Java.type('java.util.UUID').class.getMethods()",
            "Java.type('java.util.UUID').randomUUID().getClass()",
            "new (Java.type('java.util.ArrayList'))().wait(1)"
    })
    void undocumentedMembersAreBlocked(String script) {
        engine.put("ioBean", new ScriptIOBean(Map.of("answer", 42), new StringOutputLogger()));
        assertThrows(ScriptException.class, () -> engine.eval(script));
    }

    @Test
    void documentedJavaTypesWork() throws ScriptException {
        assertEquals(0, engine.eval("new (Java.type('java.util.ArrayList'))().size()"));
        assertEquals(1, engine.eval("var m = new (Java.type('java.util.HashMap'))(); m.put('a', 1); m.size()"));
        assertEquals(36, engine.eval("Java.type('java.util.UUID').randomUUID().toString().length"));
    }

    /** Filters call Java String methods on what getters return, as they did on Nashorn. */
    @Test
    void javaStringMethodsWorkOnValuesReturnedByJava() throws ScriptException {
        engine.put("path", new Scoped() {
            public String simplePath() {
                return "/api/Orders/42";
            }
        }.simplePath());
        assertEquals(true, engine.eval("path.contains('Orders')"));
        assertEquals(true, engine.eval("path.startsWith('/api') && path.endsWith('42')"));
        assertEquals(4, engine.eval("path.indexOf('Orders') - 1"));
        assertEquals("/api/orders/42", engine.eval("path.toLowerCase()"));
        assertEquals("/api/Orders/7", engine.eval("path.replace('42', '7')"));
        assertEquals(4, engine.eval("path.split('/').length"));
        assertEquals(true, engine.eval("'abc'.contains('b')"));
        assertEquals(true, engine.eval("String(path).contains('api')"));
    }

    /** The Base64 and String idioms external filters use to decode a recorded value. */
    @Test
    void base64AndJavaStringWork() throws ScriptException {
        assertEquals("hello", engine.eval("""
                var Base64 = Java.type("java.util.Base64");
                var JavaString = Java.type("java.lang.String");
                var encoded = Base64.getEncoder().encodeToString(new JavaString("hello").getBytes("UTF-8"));
                String(new JavaString(Base64.getDecoder().decode(encoded), "UTF-8"));
                """));
        assertEquals("hi", engine.eval("""
                var bytes = java.util.Base64.getDecoder().decode("aGk=");
                String(new java.lang.String(bytes, "UTF-8"));
                """));
    }

    @Test
    void threadsAreStillOutOfReach() {
        assertThrows(ScriptException.class, () -> engine.eval("Java.type('java.lang.Thread').sleep(1)"));
        assertThrows(ScriptException.class, () -> engine.eval("java.lang.Thread.sleep(1)"));
        assertThrows(ScriptException.class, () -> engine.eval("Java.type('java.lang.String').class.getClassLoader()"));
        assertThrows(ScriptException.class, () -> engine.eval("new (Java.type('java.lang.String'))('x').getClass()"));
    }

    @Test
    void collectionsWorkWithLambdasAndIteration() throws ScriptException {
        assertEquals("a,b,c", engine.eval("""
                var list = new (Java.type('java.util.ArrayList'))();
                list.add('c'); list.add('a'); list.add('b');
                Java.type('java.util.Collections').sort(list);
                var out = [];
                for (var s of list) { out.push(s); }
                out.join(',');
                """));
        assertEquals(2, engine.eval("""
                var l = new (Java.type('java.util.ArrayList'))();
                l.add(1); l.add(2); l.add(3);
                l.removeIf(function (n) { return n == 2; });
                l.size();
                """));
        assertEquals("v", engine.eval("""
                var m = new (Java.type('java.util.HashMap'))();
                m.put('k', 'v');
                m.get('k');
                """));
    }

    @Test
    void tankScriptModelsWork() throws ScriptException {
        assertEquals("step", engine.eval(
                "Java.type('com.intuit.tank.script.models.ScriptStepTO').builder().withName('step').build().getName()"));
    }

    @Test
    void scriptModelsCanBeReadAndBuiltThroughImmutableLists() throws ScriptException {
        List<ScriptStepTO> steps = List.of(ScriptStepTO.builder().withUuid("a").withType("request")
                .withHostname("qa.example.com").build());
        ScriptTO script = ScriptTO.builder().withName("checkout").withSteps(steps).build();
        StringOutputLogger output = new StringOutputLogger();
        new ScriptRunner().runScript("filter.js", """
                var script = ioBean.getInput('script');
                var steps = new (Java.type('java.util.ArrayList'))(script.getSteps());
                steps.removeIf(function (s) { return s.getHostname() == 'qa.example.com'; });
                var Step = Java.type('com.intuit.tank.script.models.ScriptStepTO');
                steps.add(Step.builder().withType('sleep').withName('pause').build());
                script.setSteps(steps);
                ioBean.println(script.getName() + ' ' + script.getSteps().size() + ' ' + script.getSteps().get(0).getType());
                """, engine, Map.of("script", script), output);
        assertTrue(output.getOutput().contains("checkout 1 sleep"), output.getOutput());
        assertEquals(List.of("sleep"), new ArrayList<>(script.getSteps()).stream().map(ScriptStepTO::getType).toList());
    }

    @Test
    void allowedMembersAreExactlyTheDocumentedOnes() {
        List<String> names = ScriptHostApi.allowedMembers().stream()
                .map(m -> m.getDeclaringClass().getName() + "#" + m.getName()).distinct().toList();
        for (String forbidden : List.of("#getClass", "#wait", "#notify", "#notifyAll", "#getOutputs",
                "#getContext", "#getHttpclient", "#getLogUtil", "#variableExists", "#removeVariable")) {
            assertTrue(names.stream().noneMatch(n -> n.endsWith(forbidden)), forbidden + " must not be allowed: " + names);
        }
        for (String required : List.of("ScriptIOBean#println", "ScriptIOBean#getInput", "ScriptIOBean#setOutput")) {
            assertTrue(names.stream().anyMatch(n -> n.endsWith(required)), required + " is documented: " + names);
        }
    }
}
