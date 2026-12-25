# Supplemental Tools

Tank ships five tools that run on your own machine, alongside the controller:

| Tool | File | What it does |
|---|---|---|
| [Agent Visual Debugger](#agent-visual-debugger) | `Tank-Debugger-all.jar` | Steps through a script request by request. With `--headless`, replays a project, a saved script or a script file from the command line |
| [Script Filter Editor](#script-filter-editor) | `Tank-Script-Runner-all.jar` | Writes and tests external (JavaScript) filters against a Tank XML script |
| [Tank Proxy](#tank-proxy-recorder) | `Tank-Proxy-pkg.zip` | Records a browser session as a Tank XML script to upload |
| [API Test Harness](#api-test-harness) | `apiharness-1.0-all.jar` | The agent's harness, for running a harness XML file locally from the command line |
| [Tank MCP Server](#tank-mcp-server) | `Tank-MCP-all.jar` | Gives an AI assistant tools to read, filter and fix Tank scripts |

All of them need Java 21 or later. Each one is built with the controller that serves it, so download them from the controller you use.

## Downloading the tools

### From the web UI
Open the `Tools` page. It lists each tool with the controller's version and build date, and a download link for each.

!!! note "Release builds only"
    The controller has the tools only when it was built with `mvn clean install -P release`. A development build has none: the download returns 404, and the Tools page in the new UI shows "Not included in this build".

### With an API token
Scripts and CI jobs can download each tool from the [REST API](api/index.md) with a user's API token, instead of a web login:

| Tool | Endpoint | File |
|---|---|---|
| Agent Visual Debugger | `GET /v2/tools/debugger` | `Tank-Debugger-all.jar` |
| Script Filter Editor | `GET /v2/tools/script-runner` | `Tank-Script-Runner-all.jar` |
| Tank Proxy | `GET /v2/tools/proxy` | `Tank-Proxy-pkg.zip` |
| API Test Harness | `GET /v2/tools/api-harness` | `apiharness-1.0-all.jar` |
| Tank MCP Server | `GET /v2/tools/mcp` | `Tank-MCP-all.jar` |

```bash
curl -fsS -H "Authorization: Bearer $TANK_TOKEN" -o Tank-Debugger-all.jar <tank_url>/v2/tools/debugger
```

| Status | Meaning |
|---|---|
| 200 | The file |
| 401 | No user is signed in, or the token is invalid |
| 403 | The agent token was used. These endpoints need a user's token or session |
| 404 | The controller was built without `-P release`, so it has no tools |

Create your API token on your account page in the web UI (see [Authentication](api/index.md#authentication)).

## Agent Visual Debugger
`Tank-Debugger-all.jar` runs a script on your machine one request at a time, showing each request, response and variable as it goes.

Start it by double-clicking the jar, or from the command line. On the command line you can give the controller URL, and optionally your API token, as positional arguments:

```bash
java -jar Tank-Debugger-all.jar                                  # pick the Tank instance later
java -jar Tank-Debugger-all.jar https://tank.example.com      # connect to this controller
java -jar Tank-Debugger-all.jar https://tank.example.com <token>
```

### Using the debugger
- **Connect to a Tank:** `File > Select Tank Instance...` asks for the base URL and your API token. It checks the connection before using it.
- **Load a script:** open a file from disk, or use `Choose Script` or `Choose Project` to load one from the connected controller. `Reload` fetches it again. `Choose Datafile` and `Show Project Variables` supply the data a project's script uses.
- **Run:** `Start`, `Next Step`, `Skip`, `Run to Breakpoint...`, `Pause` and `Stop` are on the toolbar, the `Run` menu and the script's right-click menu. Set breakpoints and skipped steps with `Toggle Breakpoint` and `Toggle Skip Step` on the right-click menu, and clear them all with `Clear All Breakpoints` and `Clear All Skips`.
- **HTTP client:** pick which agent HTTP client runs the requests. The list comes from the connected controller.
- **Sleep and think steps:** the `Run Sleep Steps` and `Run Think Steps` check boxes decide whether timing steps actually wait. Both are off by default.
- **Output:** the `Actions` menu saves the requests and responses (`debuggerOutput.txt`) or the log (`debuggerLog.txt`), and clears the log output.

### debugger.properties
On first use the debugger writes `debugger.properties` to the directory you start it from. Edit it to list the controllers in the `Select Tank Instance` drop-down and to set the timing-step defaults:

```properties
# One line per controller: tank.instance.<name>=<base url>
tank.instance.TANK=http://tank-url

# Set to true to run sleep/think steps, false to skip them
run.sleep.steps=false
run.think.steps=false
```

When you connect to an instance from the list with a token, the debugger saves that token in the same file as `tank.token.<name>`. Keep the file private.

### Headless mode
With `--headless`, the same jar replays a Tank project from the command line, with no window. It is meant for Jenkins jobs and scripts. It writes the `authid` and the result of each step to files in the current directory.

```bash
java -jar Tank-Debugger-all.jar --headless -h=<controller_base_url> -p=<projectId> -t=<token>
```

While you are still building a script, you can replay it without making a project. Use `--script-id` for a saved script, or `--script-file` for a harness XML file, which is what `GET /v2/scripts/harness/download/{scriptId}` returns. A script on its own has no project variables, so set the ones it needs with `--var`:

```bash
java -jar Tank-Debugger-all.jar --headless -h=<controller_base_url> -t=<token> \
    --script-id=<scriptId> --var host=https://qa.example.com --stop-at-step=20 --allow-unfiltered
```

| Option | Meaning |
|---|---|
| `--headless` | Run from the command line. Without it, the visual debugger opens |
| `-h`, `--host` | Tank controller URL, for example `https://tank.example.com` (required; include the context path, such as `/tank`, if the war isn't deployed as `ROOT.war`) |
| `-p`, `--project` | Id of the Tank project whose script to run, with the project's variables |
| `--script-id` | Id of a saved script to run without a project |
| `--script-file` | A harness XML file to run. The controller still provides the agent headers |
| `-t`, `--token` | Tank API token. Defaults to the `TANK_TOKEN` environment variable, which keeps the token out of the process list (one of the two is required) |
| `--var name=value` | A variable to add, or to set over the project's. Repeat it for more |
| `--stop-at-step` | Run steps 1 to n only. The rest are neither run nor reported |
| `--allow-unfiltered` | Run a script that fails the hostname replacement check, with a warning, instead of exiting with code 1 |
| `--help` | Usage and exit codes |
| `--version` | Build version and git commit |

Give exactly one of `-p`, `--script-id` and `--script-file`.

The exit code reports whether the run finished. It does not validate the result: read `output.log` for that.

| Code | Meaning |
|---|---|
| 0 | The run finished |
| 1 | The script failed the hostname replacement check (not filtered for production) |
| 2 | Invalid command line arguments |
| 3 | Could not get the project or script from Tank, or read the script file |
| 4 | The run could not be started or did not finish |

Output files, written to the current working directory:

- `output.log`: the result summary, one `key,value` per line. The line `authid,<value>` is the authid. Other lines: `project`, `project_id`, `username`, `srsversion`, `total_steps`, `total_executed`, `execution_percentage`, `taxhub_flow`, `filing_status`, `timestamp`. Failed steps also log the full request, response and variables.
- `validation-report.json`: every step with its pass or fail result, request, response, changed variables and validation errors. The `summary` also says what was replayed (`source`: `project`, `script` or `file`, and `scriptId`) and `stopAtStep`.
- `debugger.log`: general debug log.

The machine must reach the Tank controller over HTTP(S), and the hosts the replayed script calls.

## Script Filter Editor
`Tank-Script-Runner-all.jar` (window title "Intuit Tank Script Filter Editor") is for writing and testing external filters: scripts that change a Tank script's steps when an internal [filter](key-concepts/filters.md) can't express the change.

```bash
java -jar Tank-Script-Runner-all.jar
java -jar Tank-Script-Runner-all.jar https://tank.example.com <token>
```

The optional positional arguments are the controller URL (default `http://localhost:8080/`) and your API token. The controller is only used in remote storage mode.

To test a filter:

1. `Select Tank XML` > `Select File...` loads a script exported from Tank (`GET /v2/scripts/download/{scriptId}` returns this format).
2. Choose the script language, write the filter in the editor, and click `Run Script`. The filter reads the loaded script with `ioBean.getInput("script")`, the same input the controller gives external filters when it applies them, and can log with `ioBean.println`, `ioBean.debug` and `ioBean.error`. Output appears in the lower pane.
3. `Show XML` displays the script after the filter ran; `Save XML` writes it to a file.

`Open Script...`, `Save Script...` and `Save Script As...` work on the local disk in local storage mode (the default). `Toggle Storage Mode` switches to remote mode, where they list and save the controller's external scripts instead.

!!! note "Languages"
    JavaScript (GraalJS) is always included. Groovy and Ruby (JRuby) appear in the language list only when the jar was built with `mvn clean install -P release,script-engines`.

## Tank Proxy (recorder)
The Tank Proxy records the traffic of a browser session and saves it as Tank XML, which you then upload as a new script (see [Importing a recorded Script](key-concepts/scripts.md#importing-a-recorded-script)).

!!! tip "No proxy needed"
    A HAR file saved from your browser's developer tools imports the same way, so you can record without installing anything. See [Importing a recorded script](key-concepts/scripts.md#importing-a-recorded-script).

`Tank-Proxy-pkg.zip` unzips to an `Intuit-Tank-Proxy` directory containing:

| File | Purpose |
|---|---|
| `Tank-Proxy-all.jar` | The recording proxy |
| `startProxy.sh` | Runs `java -jar Tank-Proxy-all.jar` |
| `recording-proxy-config-default.xml` | Default settings: port `8888`, output file `outputFile.xml`, and image and PDF response bodies excluded |
| `readme.txt` | Setup notes |

Run it from that directory, so it finds the configuration and keeps its certificate authority there:

```bash
cd Intuit-Tank-Proxy
java -jar Tank-Proxy-all.jar
```

### Trusting the proxy's certificate authority
The first time you click `Start Recording`, the proxy creates a certificate authority for this installation in its working directory: `auto_generated_ca.p12` holds the private key it signs HTTPS certificates with, and `auto_generated_ca.pem` is the certificate. To record HTTPS sites, import `auto_generated_ca.pem` into your browser or operating system as a trusted certificate authority ("OWASP Custom CA for Tank"). On Windows you can import it from the command prompt with `certutil -user -addstore Root auto_generated_ca.pem`.

Keep `auto_generated_ca.p12` private: anyone who has it can intercept HTTPS traffic from a browser that trusts the CA. If you delete it, the proxy creates a new CA, and you trust the new `auto_generated_ca.pem` instead.

!!! warning "Proxy packages from Tank 5.0.7 and earlier"
    Earlier packages shipped the same certificate authority to everyone, and its private key is public. If you trusted "OWASP Custom CA for Tank" from one of those packages, remove it from your browser and operating system trust stores, and delete the old `auto_generated_ca.p12` and `auto_generated_ca.pem` so the proxy creates a new CA.

### Recording a session
1. Set your browser's HTTP and HTTPS proxy to `localhost` and the proxy port (8888 by default).
2. Optionally open `File > Settings` to change the port, the output file and the request and body inclusion and exclusion rules. The settings dialog can save and open them as XML files.
3. Click `Start Recording` (also in the `Session` menu). `Pause Recording` and `Stop Recording` are next to it. The first time, trust the new certificate authority (see above) before you browse to HTTPS sites.
4. Exercise the application in the browser. Each transaction appears in the table; use the filter box to search them and `Delete Selected` to drop ones you don't want. A WebSocket connection appears as one row, for its handshake, and the `WS Messages` column counts the messages recorded on it; deleting or filtering out that row drops its messages too.
5. Click `Stop Recording`, then `Save` (`File` menu). `File > Open Recording...` reopens a saved recording, and `Session > Hosts...` lists the hosts that were recorded.
6. Upload the saved XML to Tank as a new script.

### Recording WebSockets
The proxy records WebSocket connections along with the HTTP traffic: the handshake, each text or binary message in either direction, and the close. Uploaded to Tank they become [WebSocket steps](key-concepts/scripts.md#websocket-steps).

- While recording, the proxy removes the `Sec-WebSocket-Extensions` header from the handshake, so the browser and server don't compress messages and the recording can read them. The application behaves the same, with larger messages on the wire. If a server compresses anyway, the connection still works but its messages are not recorded.
- Pings and pongs are passed through and not recorded.
- A message larger than 4 MB is passed through and not recorded.
- The inclusion and exclusion rules apply to the handshake. If they exclude it, the connection's messages are not recorded either.

## API Test Harness
`apiharness-1.0-all.jar` is the harness the agents run. Locally it runs a harness XML file (which you can download with `GET /v2/projects/download/{projectId}` or `GET /v2/scripts/harness/download/{scriptId}`) from the command line, which helps when you debug a script:

```bash
java -jar apiharness-1.0-all.jar -tp=<test plan file> [options]
```

| Option | Meaning |
|---|---|
| `-tp=<file>` | The harness XML file to run. Several files can be given, separated by commas |
| `-users=<n>` | Number of users to run concurrently |
| `-start=<n>` | Number of users to start with |
| `-ramp=<minutes>` | Time to get from the start users to the full number of users |
| `-time=<minutes>` | Length of the simulation |
| `-d` | Debug: step through each request |
| `-t` | Trace: print each request |

The harness's other options (`-http`, `-token`, `-jobId` and so on) are how a controller starts an agent, and are not needed for a local run.

## Tank MCP Server
`Tank-MCP-all.jar` is a [Model Context Protocol](https://modelcontextprotocol.io) server. It lets an AI assistant, such as Claude Code, work with Tank scripts and filters through the REST API. The assistant can read a script, search and replace in its steps, preview and apply filters, edit steps, and import a HAR recording. The server runs on your machine over stdio and acts with your API token, so it can do only what your user can do.

Configure it with environment variables:

| Variable | Meaning |
|---|---|
| `TANK_URL` | Tank controller URL, with its context path if it has one (required) |
| `TANK_TOKEN` | Your API token (required) |
| `TANK_MCP_HOME` | Where snapshots, downloads and replay runs are kept (default `~/.tank-mcp`) |
| `TANK_DEBUGGER_JAR` | The `Tank-Debugger-all.jar` that replays run. By default the server downloads it from the controller once per session, so it matches that controller |

To add it to Claude Code:

```bash
claude mcp add tank --env TANK_URL=https://tank.example.com --env TANK_TOKEN="$TANK_TOKEN" \
    -- java -jar /path/to/Tank-MCP-all.jar
```

Or add it to a project's `.mcp.json`. Claude Code expands `${TANK_TOKEN}` from your environment, so the token stays out of the file:

```json
{
  "mcpServers": {
    "tank": {
      "command": "java",
      "args": ["-jar", "/path/to/Tank-MCP-all.jar"],
      "env": { "TANK_URL": "https://tank.example.com", "TANK_TOKEN": "${TANK_TOKEN}" }
    }
  }
}
```

If the `java` on your `PATH` is older than 21, set `command` to the full path of a Java 21+ `bin/java`.

| Tools | What they do |
|---|---|
| `list_projects`, `get_project`, `list_scripts` | Find projects and scripts |
| `get_script_steps`, `get_step_response` | Read a script, one line per step or in full, and a step's recorded response |
| `search_steps`, `replace_in_steps`, `validate_script` | Search, replace (preview, or save) and check a script |
| `edit_script_steps` | Set fields on steps, delete steps and insert steps, then save |
| `list_filters`, `get_filter`, `list_filter_groups`, `get_filter_group` | Read filters and filter groups |
| `create_filter`, `update_filter`, `create_filter_group`, `update_filter_group` | Write filters and filter groups |
| `preview_filters`, `apply_filters_to_script` | Show what filters would change, or apply them to a saved script |
| `import_recording`, `copy_script`, `download_script` | Import a HAR or proxy recording, copy a script, save a script as Tank XML or harness XML |
| `restore_script_snapshot` | Undo a change |
| `prepare_har` | Clean a browser HAR on your machine before importing it: remove third-party services, static assets and recorded cookies, and replace passwords, secrets and API keys with `#{variables}`. Tank's import keeps every header, cookie and body it is given, so this keeps the recording user's secrets out of Tank. The original file is not changed |
| `analyze_script`, `suggest_filters`, `apply_correlation` | Find what a script or HAR needs before a load test (hosts to parameterize, third-party services, static assets, browser headers, recorded credentials, values to correlate), draft filters for it, and turn a value a response hands out into a variable everywhere later requests send it |
| `replay`, `get_replay`, `get_replay_step`, `list_replays`, `get_replay_files`, `cancel_replay` | Replay a project, saved script or harness XML file with the [headless debugger](#headless-mode), and read the verdict, each failed step's cause, and any step's full request and response |

Changes to a script are made in place. Before every change, the server saves the script as it was to `TANK_MCP_HOME/snapshots/<scriptId>/`, and returns that file's path with a diff of the change. `restore_script_snapshot` puts a snapshot back. Edits that pass the `modified` value they read are refused if someone else saved the script since. The server never returns your token, and it logs only to stderr.

A replay runs the headless debugger in its own process, in its own directory under `TANK_MCP_HOME/runs/`, and sends real requests to the hosts in the script. The token is passed to it in the environment, not on its command line. Up to 8 replays run at once; the rest wait. Each result has a verdict: PASS, PASS WITH WARNINGS (a clean run whose debugger log has warnings), FAIL (a failed step, or an unfiltered script) or ERROR (the debugger could not run). Each failed step names the script it ran from, with the step's uuid and its position in that script, so the step can be found and fixed even in a project with several scripts.

`analyze_script` reads the recorded responses from Tank, so it takes a while on a large script; `max_responses` limits how many it reads. JSON lookups it suggests use the agent's syntax: a slash path such as `/data/items[1]/id`, with arrays counted from 1. Correlations it finds in HTML pages or redirects have no lookup the agent can run, and are left to you.

The repository's `.claude` folder has Claude Code instructions that use these tools: the `validate-project` skill replays projects and reports the results, the `tank-record` skill guides the capture of a browser recording (a DevTools HAR export, or a Playwright codegen recording that can be re-run) and cleans and imports it, the `tank-filter` skill takes a recording through analysis, filters and correlation with your approval at each step, and the `tank-debug` skill replays a script, diagnoses each failure, fixes the script and replays again, for up to five rounds. Two subagents keep large outputs out of the conversation: `tank-correlation-analyst` reviews a script's correlations, and `tank-failure-triage` diagnoses a failed replay.

## Jenkins plugin (not built)
`tools/jenkins_plugin` holds the source of an old Jenkins plugin that started a Tank Proxy before a build and stopped it afterwards. It is not part of any build (its module is commented out in `tools/pom.xml`) and is not shipped. To run Tank from Jenkins, download the tools with an [API token](#with-an-api-token) and use the debugger's [headless mode](#headless-mode) or the [REST API](api/index.md).
