---
name: tank-filter
description: Clean up a recorded Tank script for load testing with the Tank MCP server. Analyzes the script (or a HAR before import), proposes filters for hosts, third-party services, static assets and browser headers, previews and applies the ones the user approves, and turns values the server hands out (tokens, ids, csrf values) into variables. Use when the user asks to filter, clean up, parameterize or correlate a Tank script, or to get a fresh recording ready to replay.
argument-hint: <script id or name | path to .har> [product name]
---

# Filter and correlate a Tank script

Turns a raw recording into a script that replays against any environment: requests the load test shouldn't make
are removed, hosts become `#{variables}`, and values the server hands out are read from its responses instead of
being sent as recorded. Uses the Tank MCP server's tools (`mcp__tank__*`). If they are missing, tell the user how
to set the server up (`docs/supplemental-tools.md`, "Tank MCP Server") and stop.

The tools edit scripts in place. Every write snapshots the script first and returns the snapshot path;
`restore_script_snapshot` puts it back. Filters are shared Tank objects that other users may apply: create new
ones, and change an existing filter only when the user names it.

## Inputs

From `$ARGUMENTS` or the conversation:

1. **The recording**: a script id, a script name (find it with `list_scripts` and `query`; ask if several match), or
   the absolute path of a `.har` file.
2. **Product name**, optional: set on the filters it creates, so they're easy to find again.

For a `.har` file, run steps 1 and 2 on the file, then have the user import it (`import_recording`, see the
`tank-record` skill when available) and continue from step 3 with the new script id. Correlation needs a saved
script: its steps have the uuids `apply_correlation` edits.

## 1. Analyze

Call `analyze_script` with `script_id` (or `har_file`). On a large script, or when the result would flood the
conversation, delegate this step to the `tank-correlation-analyst` subagent and work from its summary.

Read the result for:

- `hosts`: `first-party` hosts get a host variable, `third-party service` hosts are removed, `other` hosts need the
  user's decision, `parameterized` hosts are already done.
- `staticAssets`: how many requests are images, scripts, styles and fonts.
- `headersToStrip`: browser hints and tracing ids that describe the recording, not the user.
- `sensitive`: request parts that look like credentials (keys only). Tell the user: a recorded password or bearer
  token replays as is, and is visible to everyone who can read the script. Suggest a `#{variable}` or a data file.
- `correlations`: see step 5.
- `requestsWithoutValidation`: mention it; `tank-debug` can add validations later.

## 2. Propose filters

Call `suggest_filters` with the same source and `product_name`. It drafts, and creates nothing:

| Draft | What it does |
|---|---|
| `Host <host> to #{var}` | Replaces the recorded host with a variable. One per first-party host. Without it the headless debugger's hostname check fails. |
| `Remove third-party services` | Removes analytics, ads, tag managers and monitoring calls. |
| `Remove static assets` | Removes requests for `.js`, `.css`, images, fonts and media, which a browser mostly serves from its cache. |
| `Strip browser and tracing headers` | Removes `sec-ch-*`, `sec-fetch-*`, `traceparent` and similar headers. |

Before showing them, check `list_filters` for filters that already do the same job (same product, same host or
same purpose). Offer to reuse those instead of creating duplicates.

Show the user one table: each proposed filter, what it changes and how many requests it affects, plus
`hostsToDecide` with a keep, parameterize or remove choice for each. Ask which to create. Some apps serve their
own JavaScript bundles from the first-party host and need them in the test: ask before removing static assets if
the user cares about that traffic.

## 3. Create and preview

For each approved draft, call `create_filter` with its `filter` object (adjust names and values the user changed)
and keep the returned ids. Then call `preview_filters` with `script_id` and `filter_ids` in this order: removals
first, then header stripping, then host replacement.

Summarize the diff for the user: steps removed, steps changed, and any surprise, such as a first-party API call
caught by the static-asset pattern. Fix the filter with `update_filter` and preview again until the user is happy.

If the user wants the filters reused on later recordings, create a filter group with `create_filter_group`
(`{name, productName, filterIds}`).

## 4. Apply

On the user's yes, call `apply_filters_to_script` with `script_id` and the `filter_ids` (or `filter_group_ids`) in
the same order. Report the snapshot path and the diff summary.

List the `projectVariables` from `suggest_filters`, each with its recorded value: every project that runs the script
needs them (for example `host` = `qa.example.com`). For a replay without a project, pass them as `replay`'s
`variables`.

## 5. Correlate

Take the `correlations` from a fresh `analyze_script` on the filtered script, since filters may have removed some
uses. Show the user a table: variable, where the value comes from (step n, location, lookup), how many later
requests send it back, and whether it's `alreadyAssigned`. Skip the ones already assigned. Value previews are
truncated on purpose: don't try to recover the whole value.

For each correlation the user accepts, with `applyWith: apply_correlation`:

1. Call `apply_correlation` with `script_id`, `source_uuid` (from `source.uuid`), `location`, `lookup` and
   `variable`, and `dry_run: true`. Show the replacement count and the steps that change.
2. On the user's yes, call it again without `dry_run`. Report the snapshot path.

A value that only appeared in a recorded response the analysis didn't read (`max_responses`) won't be listed; raise
`max_responses` if the script has more requests than responses read.

Correlations with `applyWith: manual` come from HTML pages or redirect `Location` headers, which the agent has no
lookup for. Explain the `note` and leave them to the user, or suggest a Logic step.

Order matters when one value contains another: apply the longer value first.

## 6. Check

Offer a replay: `replay` with `script_id`, the host variables as `variables`, and `wait: true`. A clean replay
means the script is ready for a project. For failures, use the `tank-debug` skill when available, or
`get_replay_step` to read the failed step. If the replay shows a correlation was wrong, `restore_script_snapshot`
with the snapshot from step 5 undoes it.

## Report

End with:

- Filters created (id, name) and any filter group, and the order they were applied in.
- Correlations applied (variable, source step, replacements).
- The project variables to set, with their recorded values.
- Every snapshot path, newest last, so any change can be undone.
- What's left for the user: `hostsToDecide`, manual correlations, sensitive values.
