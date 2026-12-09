# Scripting Languages

Two parts of Tank run code you write: [Logic steps](scripts.md#logic) in a script, and external [filters](filters.md). Both use the Java scripting API (JSR 223) and talk to Tank through an object called `ioBean`.

| | Logic step | External filter script |
| :- | :- | :- |
| Runs on | The agent, each time a virtual user reaches the step | The controller, when the filter is applied to a script |
| Language | JavaScript only | Chosen by the file name's extension: `.js` JavaScript, `.groovy` Groovy, `.rb` Ruby |
| Inputs (`ioBean.getInput(name)`) | `variables`, `request` (the previous request), `response` (the previous response) | `script`, the script being filtered |
| Outputs (`ioBean.setOutput(name, value)`) | `action`, which controls the flow of the test (see [Logic](scripts.md#logic)) | none; change the `script` object instead |

## Available engines

- **JavaScript** (the [GraalJS](https://www.graalvm.org/javascript/) engine) is always present, on the agent and on the controller.
- **Groovy** and **Ruby** (JRuby) are only bundled when Tank is built with the `script-engines` Maven profile:

    ```bash
    mvn clean install -P release,script-engines
    ```

    That adds them to `tank.war` (for external filter scripts) and to the `Tank-Script-Runner-all.jar` tool. The agent never has them, so Logic steps are always JavaScript.

!!! note
    The web UI tests external scripts in a sandboxed JavaScript engine, so it can only test `.js` external scripts, even on a controller built with Groovy and JRuby. Groovy and Ruby filters still run when the filter is applied.

## The `ioBean` object

| Method | Description |
| :----- | :---------- |
| `getInput(name)` | One of the inputs listed above, or `null`. |
| `setOutput(name, value)` / `getOutput(name)` | Sets or reads an output value. |
| `println(text)`, `print(text)` | Writes to the script's output. |
| `debug(text)`, `error(text)` | Writes at debug or error level. |

## What a script can use

A script can call only the members documented here, plus the helper functions below and everything built into JavaScript (`JSON`, `Date`, `Math`, regular expressions and so on). Any other call fails with an error that names the member, for example `Unknown identifier: getContext`. This includes `getClass()` and the rest of Java reflection.

| Object | Members a script can call |
| :----- | :------------------------ |
| `ioBean` | `getInput`, `getOutput`, `setOutput`, `println`, `print`, `debug`, `error` |
| `variables` | `getVariable`, `addVariable(name, value)`, `evaluate` |
| `request` | `getBody` |
| `response` | `getBody`, `getHttpCode` |
| `script`, its steps and their builders | every public method of `ScriptTO`, `ScriptStepTO` and `StepDataTO` |

To work with Java types, load them with `Java.type`. Only these are available, and a script can call their public methods, passing JavaScript functions where Java wants a lambda (`removeIf`, `sort`):

- `java.util`: `ArrayList`, `LinkedList`, `HashMap`, `LinkedHashMap`, `TreeMap`, `HashSet`, `LinkedHashSet`, `TreeSet`, `List`, `Map`, `Set`, `Collection`, `Collections`, `Arrays`, `Objects`, `Optional`, `UUID`, `Date` and `Base64`, plus `java.lang.String`.
- `com.intuit.tank.script.models`: the script classes an external filter reads and builds (`ScriptTO`, `ScriptStepTO`, `StepDataTO`).

A script can't read or write files, use the network, start processes or threads, or read environment variables. `ioFunctions.getFileData`, `getFileBytes` and `getCSVData` read only from the data file directory; a name that leads outside it returns nothing and is logged.

Passing a number or a boolean where Java expects text works, as it always did: `setVariable("count", 3)` stores `"3"`.

A script that is still running after 60 seconds is stopped, and a Logic step that is stopped fails the way any script error does. Change the limit with the `tank.script.timeout-ms` JVM option, in milliseconds (`0` removes the limit): in `jvmArgs` of the instance types in `settings.xml` for the agents (see [Configuration](../installation-guide/configuration.md)), and in the controller's JVM options for external filters and the web test button.

## Logic steps

Before a Logic step runs, Tank adds helper functions in front of it: `log`, `logWithDate`, `debug`, `error`, `toJsonObj`, `toJsonString`, `getRequest`, `getResponse`, `getResquestBody` (spelled as shown), `getResponseBody`, `getVariable`, `setVariable`, `gotoGroup`, `restartPlan`, `abortScriptGroup`, `abortScript`, `abortGroup`, `terminateUser` and `setAction`. [Logic](scripts.md#logic) describes each one. An administrator can change them in the `logic-step` section of the controller's `settings.xml`.

`getVariable` and `setVariable` work on the same [variables](functions_variables.md) as the rest of the script. The `variables` input also has an `evaluate` method, which runs `#{...}` expressions, so a Logic step can call the built-in functions:

```javascript
var vars = ioBean.getInput("variables");
var id = vars.evaluate("#{stringFunctions.getUUID()}");
setVariable("requestId", id);
```

## External filter scripts

An external filter script gets the script being filtered as `script` and edits it in place. Its list of steps can't be changed directly: copy it, change the copy and set it back.

```javascript
var script = ioBean.getInput("script");
var steps = new (Java.type("java.util.ArrayList"))(script.getSteps());
ioBean.println(script.getName() + " has " + steps.size() + " steps");
script.setSteps(steps);
```

You can develop and run filter scripts outside Tank with the Script Runner tool (`tools/script_filter_pkg/target/Tank-Script-Runner-all.jar`), which offers every language it was built with.
