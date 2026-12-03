package com.intuit.tank.tools.script;

import com.oracle.truffle.js.scriptengine.GraalJSScriptEngine;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.HostAccess;

import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import java.util.Set;

/**
 * Factory for obtaining a JavaScript {@link ScriptEngine}.
 *
 * <p>When GraalVM JS is on the classpath a new script engine (one GraalVM context) is returned per
 * call, with host access restricted to Tank packages that scripts legitimately need. All of them
 * share one process-wide GraalVM {@link Engine}, so parsed and compiled code is cached across
 * calls instead of being rebuilt, and each context is cheap. Callers should {@link #close} the
 * engine when finished so its context is released promptly.
 * Falls back to whatever JSR-223 "js" engine the JVM provides.
 */
public final class JsEngineFactory {

    /**
     * Package prefixes that user-authored scripts are allowed to access via
     * {@code Java.type()} / {@code importPackage()}.  Anything outside this
     * list is blocked to prevent arbitrary class access (e.g. Runtime, ProcessBuilder).
     */
    private static final Set<String> ALLOWED_PACKAGE_PREFIXES = Set.of(
            "com.intuit.tank.script.models.",
            "java.util."
    );

    private static final boolean GRAALVM_AVAILABLE;

    static {
        boolean available;
        try {
            Class.forName("com.oracle.truffle.js.scriptengine.GraalJSScriptEngine");
            available = true;
        } catch (ClassNotFoundException e) {
            available = false;
        }
        GRAALVM_AVAILABLE = available;
    }

    /** Lazily created holder, so the shared engine only exists when GraalVM JS is used. */
    private static final class SharedEngine {
        static final Engine INSTANCE = Engine.newBuilder()
                .allowExperimentalOptions(true)
                .option("engine.WarnInterpreterOnly", "false")
                .build();
    }

    private JsEngineFactory() {}

    /**
     * Releases the context behind an engine from {@link #createJsEngine()}. The shared GraalVM
     * engine stays open. Safe to call with null or with a non-GraalVM engine.
     */
    public static void close(ScriptEngine engine) {
        if (engine instanceof AutoCloseable) {
            try {
                ((AutoCloseable) engine).close();
            } catch (Exception e) {
                // the step has already run; a failed close only delays the release until GC
            }
        }
    }

    static boolean isAllowedClass(String className) {
        for (String prefix : ALLOWED_PACKAGE_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return a JS {@link ScriptEngine} configured for restricted host access.
     *         A new script engine is created per call because GraalVM contexts cannot
     *         be safely reused after script evaluation, but it runs on the shared
     *         GraalVM {@link Engine}. Pass it to {@link #close(ScriptEngine)} when done.
     */
    public static ScriptEngine createJsEngine() {
        if (GRAALVM_AVAILABLE) {
            return GraalJSScriptEngine.create(SharedEngine.INSTANCE,
                    Context.newBuilder("js")
                           .allowExperimentalOptions(true)
                           .allowHostAccess(HostAccess.ALL)
                           .allowHostClassLookup(JsEngineFactory::isAllowedClass)
                           .option("js.ecmascript-version", "2025")
                           .option("js.nashorn-compat", "true"));
        }
        // GraalVM not on classpath — fall back to whatever JSR-223 provides
        return new ScriptEngineManager().getEngineByExtension("js");
    }
}
