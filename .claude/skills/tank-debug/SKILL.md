---
name: tank-debug
description: Make a Tank script replay cleanly with the Tank MCP server. Replays a project or script with the headless debugger, diagnoses each failure (missing correlation, wrong lookup, stale value, missing variable, unfiltered host, auth, environment), applies the smallest fix to the script in place, and replays again until it passes or nothing more can be fixed. Use when the user asks to debug, fix, repair or get a failing Tank script or project to pass.
argument-hint: <project or script, by name or id> [name=value ...]
---

# Debug a Tank script until it replays cleanly

Loops through replay, triage, fix and replay again on one project or script. It uses the Tank MCP server's tools
(`mcp__tank__*`) and the `tank-failure-triage` subagent. If the tools are missing, tell the user how to set the
server up (`docs/supplemental-tools.md`, "Tank MCP Server") and stop.

Two rules hold throughout:
- **Every replay sends real requests** to the hosts in the script, as one virtual user. Replay only the project or
  script the user named, against the environment its variables point at.
- **Script edits are made in place.** Each edit saves a snapshot first and returns its path, and
  `restore_script_snapshot` undoes it.

## Inputs

From `$ARGUMENTS` or the conversation:

1. **What to replay**: a project or a script, by name or id. Find a name with `list_projects` or `list_scripts`
   (`query` set to the name) and keep only exact matches; ask if there are several or none.
2. **Variables**: `name=value` pairs to set over the project's own, or for a script on its own (which has none).
   For a script on its own, ask for the variables it uses (`#{host}` and the like) if the user didn't give them.
   `get_project` shows a project's variables when the script belongs to one.

## The loop

Start a list of changes: for each one, the round, the step, the cause, the fix and the snapshot path.

Repeat, for at most **5 rounds**:

1. **Replay.** Call `replay` with `project_id` or `script_id`, the `variables`, and `wait: true`.
   - **PASS:** stop and report.
   - **PASS WITH WARNINGS:** read the warnings. Fix the script if they come from it; otherwise report them and stop.
   - **ERROR:** the debugger couldn't run. Read `consoleTail`, tell the user what to fix in the setup (id, token,
     Tank URL, a missing variable or data file), and stop. Don't touch the script.
   - **FAIL because the script isn't filtered** (the hostname check): suggest the `tank-filter` skill, or replay
     with `allow_unfiltered: true` if the user only wants to see how far the script gets. Ask which.
2. **Triage.** With one or two simple failed steps, diagnose them yourself, the way the subagent's procedure
   does: `get_replay_step`, then the recording. Otherwise give the subagent the `run_id` (and the script id) and
   use its JSON:

   ```
   Agent(subagent_type: "tank-failure-triage", prompt: "Diagnose run <run_id> of <project|script> <id>.")
   ```

3. **Decide what to fix this round.** Fix the **first** failure's cause, plus any other cause the triage marks
   `high` confidence that doesn't depend on it. Failures listed as `consequences` usually clear once their cause is
   fixed: replay before touching them.
4. **Fix.** Apply each fix with the tool the triage names:
   - `apply_correlation`: run it with `dry_run: true` first. Check the replacement count is what you expect, then
     run it for real.
   - `edit_script_steps`: read the step first (`get_script_steps`, `view: "full"`, `from`/`to` at its
     `position`). Pass `modified` from that read, and send the whole list for a list field such as `responseData`.
   - **A missing variable:** add it to the replay's `variables`. For a project, tell the user to add it to the
     project too.

   **Ask the user first** before you:
   - change or create a filter (filters are shared),
   - delete a step,
   - weaken a validation beyond the failing check,
   - change a credential,
   - apply a fix the triage rates `low`.

   Tell the user, without waiting, each change you made and its snapshot path.
5. **Check progress.** Replay again (the next round's step 1). Compare with the last round:
   - **The first failure moved later, or fewer steps fail:** keep going.
   - **The same step fails for the same cause:** the fix was wrong. Restore its snapshot with
     `restore_script_snapshot`, record the dead end, and try the triage's next hypothesis once. If that also fails,
     stop.
   - **More steps fail, or earlier ones:** restore this round's snapshots and stop.

Stop early when the only causes left are `auth`, `environment` or `unknown`: those need the user, not the script.

Keep the conversation small: don't paste replay reports, step lists or response bodies. Quote at most a line or
two of evidence.

## For a project with several scripts

Each failed step names its `script.id` and `uuid`: edit that script. The same script may be used in other
projects, so mention which other projects use it if the user asks, but don't go looking by default. When a failed
step has `candidates` instead of a uuid, the triage picks one by url; check it before editing.

## Report

End with:

- **Result**: PASS, or how far the script gets now (first failing step and why), and the run id of the last replay.
- **Changes**: a table of round, script and step (position and label), cause, what changed, and snapshot path.
  Note that `restore_script_snapshot` with a path undoes a change, newest first.
- **Variables**: any the user must add to the project, with the value the replay used.
- **Needs you**: `auth` and `environment` causes, low-confidence fixes the user declined, and dead ends.
