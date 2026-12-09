package com.intuit.tank.tools.script;

import org.graalvm.polyglot.HostAccess;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The Java members a script may call, and nothing else. Nothing is reachable unless it is named
 * here: not {@code getClass()}, not the rest of an object's public methods, not anything it returns.
 *
 * <p>This is the documented script API (docs/key-concepts/scripting.md) plus what the logic step prelude in
 * settings.xml calls. To let scripts use another member, add it here and to the docs, and add a test in
 * {@code ScriptHostApiTest}.</p>
 *
 * <p>Classes are named, not referenced, because most of them live in modules this one does not depend on. A
 * class that is not on the classpath is simply skipped.</p>
 */
final class ScriptHostApi {

    /** Methods scripts may call on the objects Tank hands them, as {@code name/parameterCount}. */
    private static final Map<String, List<String>> DOCUMENTED_METHODS = Map.of(
            "com.intuit.tank.tools.script.ScriptIOBean",
            List.of("println/1", "print/1", "debug/1", "error/1", "getInput/1", "getOutput/1", "setOutput/2"),
            "com.intuit.tank.harness.test.data.Variables",
            List.of("getVariable/1", "addVariable/2", "evaluate/1"),
            "com.intuit.tank.http.BaseRequest",
            List.of("getBody/0"),
            "com.intuit.tank.http.BaseResponse",
            List.of("getBody/0", "getHttpCode/0"));

    /**
     * Plain data classes external filters read and build ({@code script.getSteps()},
     * {@code ScriptStepTO.builder()}). Every public constructor and method is allowed, including their builders.
     */
    private static final List<String> DATA_CLASSES = List.of(
            "com.intuit.tank.script.models.ScriptTO",
            "com.intuit.tank.script.models.ScriptStepTO",
            "com.intuit.tank.script.models.StepDataTO");

    /**
     * Inert value types whose methods scripts call on what Java getters return, as they did on Nashorn
     * ({@code step.getSimplePath().contains(...)}). Their public methods are allowed except those of
     * {@code Object}, so {@code getClass()} stays blocked.
     */
    private static final List<String> VALUE_CLASSES = List.of(
            "java.lang.String", "java.lang.Integer", "java.lang.Long", "java.lang.Double",
            "java.lang.Float", "java.lang.Short", "java.lang.Byte", "java.lang.Boolean",
            "java.lang.Character", "java.math.BigDecimal", "java.math.BigInteger");

    /** What a script may pass where Java expects a lambda, for example {@code list.removeIf(function ...)}. */
    private static final List<Class<?>> FUNCTIONAL_INTERFACES = List.of(Predicate.class, Comparator.class,
            Function.class, BiFunction.class, Consumer.class, BiConsumer.class, UnaryOperator.class,
            BinaryOperator.class);

    private ScriptHostApi() {
    }

    /** @return host access that exposes only the members named in this class, with the Nashorn coercions */
    static HostAccess hostAccess() {
        HostAccess.Builder builder = HostAccess.newBuilder()
                .allowPublicAccess(false)
                .allowAccessInheritance(true)
                .allowListAccess(true)
                .allowArrayAccess(true)
                .allowMapAccess(true)
                .allowIterableAccess(true)
                .allowIteratorAccess(true);
        for (Class<?> functional : FUNCTIONAL_INTERFACES) {
            builder.allowImplementations(functional);
        }
        for (Executable member : allowedMembers()) {
            builder.allowAccess(member);
        }
        return JsEngineFactory.withNashornCoercions(builder).build();
    }

    /** @return every member scripts may call; exposed for the tests that pin the list */
    static Set<Executable> allowedMembers() {
        Set<Executable> members = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> entry : DOCUMENTED_METHODS.entrySet()) {
            Class<?> type = load(entry.getKey());
            if (type == null) {
                continue;
            }
            for (String spec : entry.getValue()) {
                String name = spec.substring(0, spec.indexOf('/'));
                int parameters = Integer.parseInt(spec.substring(spec.indexOf('/') + 1));
                int before = members.size();
                for (Method method : type.getMethods()) {
                    if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                        members.add(method);
                    }
                }
                if (members.size() == before) {
                    throw new IllegalStateException("Documented script method " + entry.getKey() + "#" + spec
                            + " no longer exists; update ScriptHostApi and the script docs");
                }
            }
        }
        List<Class<?>> data = new ArrayList<>();
        for (String className : DATA_CLASSES) {
            Class<?> type = load(className);
            if (type != null) {
                data.add(type);
                data.addAll(List.of(type.getClasses()));
            }
        }
        for (String className : VALUE_CLASSES) {
            Class<?> type = load(className);
            if (type != null) {
                data.add(type);
            }
        }
        for (String className : JsEngineFactory.allowedClassNames()) {
            if (!className.startsWith("com.intuit.")) {
                Class<?> type = load(className);
                if (type != null) {
                    data.add(type);
                    // what it hands back, such as Base64.getDecoder()
                    data.addAll(List.of(type.getClasses()));
                }
            }
        }
        for (Class<?> type : data) {
            members.addAll(List.of(type.getConstructors()));
            for (Method method : type.getMethods()) {
                if (method.getDeclaringClass() != Object.class) {
                    members.add(method);
                }
            }
        }
        return members;
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className, false, ScriptHostApi.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }
}
