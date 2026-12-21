package com.intuit.tank.tools.script;

import com.oracle.truffle.js.scriptengine.GraalJSScriptEngine;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.EnvironmentAccess;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotAccess;
import org.graalvm.polyglot.HostAccess.TargetMappingPrecedence;
import org.graalvm.polyglot.io.IOAccess;

import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Factory for obtaining a JavaScript {@link ScriptEngine}.
 *
 * <p>When GraalVM JS is on the classpath a new script engine (one GraalVM context) is returned per
 * call, with host access limited to the classes and members scripts legitimately need. All of them
 * share one process-wide GraalVM {@link Engine}, so parsed and compiled code is cached across
 * calls instead of being rebuilt, and each context is cheap. Callers should {@link #close} the
 * engine when finished so its context is released promptly.
 * Falls back to whatever JSR-223 "js" engine the JVM provides.
 *
 * <p>Scripts can call only the members listed in {@link ScriptHostApi}, which is the documented script API.
 * Anything else fails with a TypeError naming the member. They are also stopped after
 * {@link #defaultTimeoutMs()}, and file, network, process, thread and environment access is off.</p>
 */
public final class JsEngineFactory {

    /** JVM property for the longest a script may run, in milliseconds. 0 turns the limit off. */
    public static final String TIMEOUT_PROPERTY = "tank.script.timeout-ms";

    /** A script that runs longer than this is stopped unless {@link #TIMEOUT_PROPERTY} says otherwise. */
    public static final long DEFAULT_TIMEOUT_MS = 60_000;

    /** Tank's script model classes, which external filter scripts build and edit. */
    private static final String MODELS_PACKAGE = "com.intuit.tank.script.models.";

    /**
     * The only Java classes a script may load with {@code Java.type()}: the collections and value types
     * the docs and templates use, plus Tank's script models. Everything else, including the rest of
     * {@code java.util} (zip, jar, logging, concurrent, Timer, ServiceLoader, Scanner), is refused.
     */
    private static final Set<String> ALLOWED_CLASSES = Set.of(
            "java.util.ArrayList", "java.util.LinkedList", "java.util.HashMap", "java.util.LinkedHashMap",
            "java.util.TreeMap", "java.util.HashSet", "java.util.LinkedHashSet", "java.util.TreeSet",
            "java.util.List", "java.util.Map", "java.util.Set", "java.util.Collection",
            "java.util.Collections", "java.util.Arrays", "java.util.Objects", "java.util.Optional",
            "java.util.UUID", "java.util.Date", "java.util.Base64", "java.lang.String");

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

    private static Engine newSharedEngine() {
        return Engine.newBuilder()
                .allowExperimentalOptions(true)
                .option("engine.WarnInterpreterOnly", "false")
                .build();
    }

    /**
     * Lazily created holder, so the shared engine only exists when GraalVM JS is used. Contexts on one engine
     * must use an identical host access, so there is one instance of it.
     */
    private static final class SharedEngine {
        static final HostAccess HOST_ACCESS = ScriptHostApi.hostAccess();
        static final Engine INSTANCE = newSharedEngine();
    }

    /** One timer thread cancels every script that overruns, so a runaway script cannot hold its own thread. */
    private static final class Watchdogs {
        static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "script-watchdog");
            thread.setDaemon(true);
            return thread;
        });

        static {
            TIMER.setRemoveOnCancelPolicy(true);
        }
    }

    /**
     * Stops a running script when its time is up. Close it when the script ends, whichever way it ends.
     */
    public static final class Watchdog implements AutoCloseable {
        private static final Watchdog NONE = new Watchdog(null, new AtomicBoolean());

        private final ScheduledFuture<?> task;
        private final AtomicBoolean fired;

        private Watchdog(ScheduledFuture<?> task, AtomicBoolean fired) {
            this.task = task;
            this.fired = fired;
        }

        /** @return true if the time ran out and the script was cancelled */
        public boolean fired() {
            return fired.get();
        }

        @Override
        public void close() {
            if (task != null) {
                task.cancel(false);
            }
        }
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

    /** @return the longest a script may run in milliseconds, from {@link #TIMEOUT_PROPERTY}; 0 means no limit */
    public static long defaultTimeoutMs() {
        String value = System.getProperty(TIMEOUT_PROPERTY);
        if (value != null) {
            try {
                return Math.max(0, Long.parseLong(value.trim()));
            } catch (NumberFormatException e) {
                // fall through to the default rather than run scripts without a limit by mistake
            }
        }
        return DEFAULT_TIMEOUT_MS;
    }

    /**
     * Cancels the script running on this engine after {@code timeoutMs}, which makes the running
     * {@code eval} fail. Does nothing for a limit of 0 or an engine that cannot be cancelled.
     *
     * <p>Call this on the thread that is about to run the script. GraalJS creates an engine's context on
     * first use and does not guard that against a second thread, so the context is created here, before the
     * clock starts, and the timer only ever cancels that one. Were the timer thread left to ask the engine for
     * its context, a limit that ran out while the script thread was still creating it would have the timer
     * create and cancel a context of its own, and the script would run for ever.</p>
     *
     * @return a guard to close when the script ends
     */
    public static Watchdog watch(ScriptEngine engine, long timeoutMs) {
        if (timeoutMs <= 0 || !GRAALVM_AVAILABLE || !(engine instanceof GraalJSScriptEngine)) {
            return Watchdog.NONE;
        }
        Context context = ((GraalJSScriptEngine) engine).getPolyglotContext();
        AtomicBoolean fired = new AtomicBoolean();
        ScheduledFuture<?> task = Watchdogs.TIMER.schedule(() -> {
            fired.set(true);
            try {
                context.close(true);
            } catch (RuntimeException e) {
                // closing a context that is already closed does nothing, so this is a cancel that failed;
                // there is no second way to stop the script, and the timer thread must survive for the next one
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);
        return new Watchdog(task, fired);
    }

    /** @return the host access scripts get, for engines built outside this factory */
    public static HostAccess hostAccess() {
        return SharedEngine.HOST_ACCESS;
    }

    /** @return the names of the classes scripts may load */
    static Set<String> allowedClassNames() {
        return ALLOWED_CLASSES;
    }

    /** Whether a script may load this class by name ({@code Java.type}, {@code Packages}). */
    public static boolean isAllowedClass(String className) {
        return className.startsWith(MODELS_PACKAGE) || ALLOWED_CLASSES.contains(className);
    }

    /**
     * Switches off, explicitly, what GraalVM leaves off by default: file and network IO, native access,
     * guest threads and processes, environment variables, polyglot access to other languages and host
     * class loading. Stating it keeps a future default change from widening what scripts can do.
     *
     * @param builder
     *            the context being built, which is returned
     */
    public static Context.Builder withContextHardening(Context.Builder builder) {
        return builder
                .allowIO(IOAccess.NONE)
                .allowNativeAccess(false)
                .allowCreateThread(false)
                .allowCreateProcess(false)
                .allowEnvironmentAccess(EnvironmentAccess.NONE)
                .allowPolyglotAccess(PolyglotAccess.NONE)
                .allowHostClassLoading(false);
    }

    public static HostAccess.Builder withNashornCoercions(HostAccess.Builder builder) {
        return builder
                .targetTypeMapping(Number.class, String.class, null, JsEngineFactory::numberToString,
                        TargetMappingPrecedence.LOWEST)
                .targetTypeMapping(Boolean.class, String.class, null, String::valueOf,
                        TargetMappingPrecedence.LOWEST);
    }

    static String numberToString(Number n) {
        if (n instanceof Double || n instanceof Float) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                return Double.isNaN(d) ? "NaN" : (d > 0 ? "Infinity" : "-Infinity");
            }
            return new BigDecimal(Double.toString(d)).stripTrailingZeros().toPlainString();
        }
        return n.toString();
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
                    withContextHardening(Context.newBuilder("js"))
                           .allowExperimentalOptions(true)
                           .allowHostAccess(SharedEngine.HOST_ACCESS)
                           .allowHostClassLookup(JsEngineFactory::isAllowedClass)
                           .option("js.ecmascript-version", "2025")
                           .option("js.nashorn-compat", "true"));
        }
        // GraalVM not on classpath — fall back to whatever JSR-223 provides
        return new ScriptEngineManager().getEngineByExtension("js");
    }
}
