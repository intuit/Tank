---
name: validate-project
description: Validate one or more Tank projects by replaying each in the agent debugger's headless mode and reporting the results. Use when the user asks to validate, replay, or smoke-test Tank projects by name against a Tank controller (e.g. "validate projects LambdaTest and UC1.PROD.TY26 on qa-tank"). Takes the project names, and the Tank URL and API token when the Tank MCP server isn't set up for that controller.
argument-hint: [<tank_url> <token>] <project_name>[,<project_name>...]
---

# Validate Tank projects

Replays each requested Tank project with the headless debugger and reports the outcome. Use the Tank MCP server's
tools (`mcp__tank__*`) when they are available and point at the controller the user means. Otherwise use the shell
procedure at the end.

## Inputs

Take them from the arguments (`$ARGUMENTS`) or the conversation:

1. **Project names**: one or more exact project names. Accept a comma- or newline-separated list, or several
   trailing arguments. Names can contain spaces, so split on commas and newlines first. Only split on spaces when
   there are no commas and every resulting token matches a project exactly. Drop duplicates and keep the order.
2. **Tank URL and token**: needed only for the shell procedure, or when the user names a controller other than the
   one the MCP server uses (its `TANK_URL`; a replay result's `dir` and the server's startup log show it). The
   token must be a user API token: the agent token does not work.

If the names are missing, ask for them.

## With the Tank MCP server

1. **Resolve the project ids.** For each name, call `list_projects` with `query` set to the name and `size` 200.
   Keep only the results whose `name` equals the requested name exactly.
   - **No exact match:** list near matches (case-insensitive substring) and mark the name NOT FOUND.
   - **Several matches:** ask which id.
   - Don't abort the whole list for one bad name: validate the rest and report the bad one.
2. **Start every replay without waiting.** Call `replay` with `project_id` and `wait: false` for each project, and
   keep each `run_id`. The server runs up to 8 at once and queues the rest. Runs are independent: one that fails
   or hangs must not stop the others.
3. **Collect the results.** Call `get_replay` with `wait_seconds: 600` for each run in turn. If a run is still
   `running` after that, call it again; after 30 minutes in total, `cancel_replay` it and report it as timed out.
4. **Look closer only where it helps.** For each distinct failed step, `get_replay` already gives the url, status,
   validation errors and changed variables. If the cause is still unclear, call `get_replay_step` for that step to
   read the response body and the variables. If `countMismatch` is present, report the disagreement; don't pick one
   of the numbers. For each line in `debuggerLogWarnings`, say whether it affected a step.

The `verdict` field follows the rules below:

| Verdict | Meaning |
|---|---|
| PASS | Exit 0 and no failed steps |
| PASS WITH WARNINGS | Exit 0 and no failed steps, but the debugger log has warnings or the counts disagree |
| FAIL | A step failed, or the script failed the hostname replacement check (exit 1: it is not filtered) |
| ERROR | The debugger could not run: bad arguments, Tank unreachable, timeout or cancelled |

`get_replay_files` gives the paths of `output.log`, `validation-report.json` and `debugger.log`, for the report.

## Report

Report concisely. With more than one project, start with a summary table, one row per project:
`project | id | verdict | executed/total steps | success | failed | skipped`.

Then give the detail for each project:
- **FAIL and PASS WITH WARNINGS:** in full, as below.
- **Clean PASS:** one line.
- **NOT FOUND:** its near matches.

Finish with an overall line, for example "2 of 3 passed".

For each project:
- **Verdict:** PASS, PASS WITH WARNINGS, FAIL or ERROR, and why.
- **Run:** project name and id, Tank URL, distinct script steps against executions, and success, failed and skipped
  counts.
- **Failing steps:** for each distinct one, the step number, method, URL and cause (status code, validation error).
  Group repeats instead of listing every one.
- **Warnings:** the notable ones, and whether they affected results.
- **Files:** the absolute path of the run directory.

## Shell procedure (no MCP server, or a different controller)

1. **Get the jar.** Prefer the locally built `tools/agent_debugger_pkg/target/Tank-Debugger-all.jar`. If it is
   absent, or the user wants the jar that matches the controller, download it into the scratch directory:
   `curl -fsS -H "Authorization: Bearer $TOKEN" -o <dir>/Tank-Debugger-all.jar <tank_url>/v2/tools/debugger`.
   - 404 means the controller was built without `-P release`.
   - 403 means the token is not a user token.

   It needs Java 21+; check `java -version`.
2. **Resolve the project ids.** Call `GET <tank_url>/v2/projects?page=0&size=200&q=<name>`, with
   `Authorization: Bearer $TOKEN` and `Accept: application/json`, for each name. Save each response to a file and
   filter `items` by exact `name` in a script (`python3 -I`). Handle no match and several matches as above.
3. **Run headless**, all projects in parallel: one JVM per project, each in its own fresh, empty directory in the
   scratchpad, because the output files go to the current directory. Pass the token in the `TANK_TOKEN` environment
   variable, not with `-t`, so it stays out of the process list. Jars older than 5.2.8 need `-t`. Start them all in
   one Bash call and wait for all of them:
   ```
   for each project (name, id):
     d=<scratch>/validate-<safe-name>; rm -rf "$d"; mkdir -p "$d"
     ( cd "$d" && TANK_TOKEN="$TOKEN" java -jar <jar> --headless -h=<tank_url> -p=<projectId> > run.out 2>&1; echo $? > exit.code ) &
   wait
   ```
   - **Directory names:** make `<safe-name>` filesystem-safe with `printf '%s' "$name" | tr -c 'A-Za-z0-9._-' '_'`,
     and unique.
   - **Batches:** with more than about 8 projects, run them in batches of 8.
   - **Timeouts:** macOS has no `timeout`. Runs can take a minute or more, so use a long Bash timeout (up to
     600000 ms), or run in the background.
   - **Never `--version` alone:** without `--headless` it opens the GUI.
4. **Read the results** of each run from its files, not the console, which is mostly agent log noise.
   - **Exit code:**
     - 0: finished
     - 1: failed the hostname check
     - 2: bad arguments
     - 3: no project or script from Tank
     - 4: the run did not start or finish
   - **`output.log`:** the summary lines and `step,method,path,STATUS` per step, with the full request, response and
     variables for failed steps.
   - **`validation-report.json`:** `summary` and `steps[]`. Skipped steps have no `success` key, so use `.get`.
     Cross-check failures against `summary.failureCount`, and report any disagreement.
   - **`debugger.log`:** look at `WARN` and `ERROR` lines. Ignore "Child configuration with key ... has no entry in
     config file", which every run logs.

## Rules

- This replays real requests against the hosts in the script. Only run the projects the user named.
- Don't change projects, scripts or filters. This skill is read-only apart from the run output.
- Never print the token, and don't leave it in files you write.
