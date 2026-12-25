---
name: tank-record
description: Record a user journey as a Tank script. Guides the capture of a browser HAR (DevTools export, or a Playwright codegen recording that can be re-run later), cleans it locally (third-party services, static assets, recorded cookies, credentials become variables) so secrets never reach Tank, and imports it with the Tank MCP server. Use when the user asks to record, capture or import a flow, a journey or a HAR as a Tank script.
argument-hint: <start URL or path to .har> [script name] [product]
---

# Record a journey as a Tank script

Produces a Tank script from a browser recording. Tank's HAR import keeps every header, cookie and request and
response body it is given. So the HAR is cleaned on this machine with `prepare_har` before anything is uploaded.
Uses the Tank MCP server's tools (`mcp__tank__*`). If they are missing, tell the user how to set the server up
(`docs/supplemental-tools.md`, "Tank MCP Server") and stop.

**Treat a HAR as a secret.** It holds the recording user's cookies, tokens, form fields and every response they
saw. Never open one with `Read`, `cat` or `grep`, and never paste its contents into the conversation: work on it
only through `analyze_script`, `prepare_har` and `import_recording`, which report keys and counts, not values.
Don't save HARs inside the repository.

## Inputs

From `$ARGUMENTS` or the conversation:

1. **The journey**: the start URL and what the user does, step by step (for example "log in, search for a
   widget, add it to the cart, log out"). If the user already has a `.har` file, skip to "Check".
2. **Script name** and **product**, optional: default the name to the journey in a few words.
3. **Where to save the recording**: a folder outside the repository, such as `~/tank-recordings`.

## Capture

Help the user pick one way. Both need a test account in the environment the test will run against, not a real
user's.

### A. Browser DevTools (no install)

Give the user these steps for Chrome or Edge (Firefox's Network panel is similar):

1. Open a new window, open DevTools (F12) and its **Network** tab.
2. Tick **Preserve log** and **Disable cache**, and clear the list.
3. Start **signed out**, so the sign-in is part of the recording, then go to the start URL.
4. Do the journey once, at a normal pace, waiting for each page to finish loading. Don't open other tabs or click
   around outside the journey.
5. Export with the download arrow (**Export HAR**), or right-click the list and **Save all as HAR with content**.
   Recent Chrome versions offer a sanitized export, which drops `Cookie`, `Set-Cookie` and `Authorization` headers.
   It is the safer choice. But when the app sends a bearer token it got from its login response, the export with
   sensitive data lets the token be correlated later, and `prepare_har` then removes the cookies.
6. Save it in the recordings folder and give the path.

### B. Playwright codegen (a recording you can repeat)

Use this when the journey will need recording again as the app changes. It needs Node.js. The user runs it,
because it opens a browser for them:

```bash
cd ~/tank-recordings
npx playwright install chromium        # once
npx playwright codegen --target=javascript -o <name>.js --save-har=<name>.har <start URL>
```

The user does the journey in the browser that opens, then closes it; the HAR is written when the browser closes.
Suggest running it with `!` in front so the output lands in the conversation.

Then make the script safe to keep and re-run:

- **Typed credentials.** Codegen records the password the user typed as plain text in `<name>.js`. Edit the script
  so it reads `process.env.TANK_REC_USER` and `process.env.TANK_REC_PASSWORD` instead, and tell the user.
- **HAR recording.** Make sure `browser.newContext(...)` has
  `recordHar: { path: '<name>.har', content: 'embed' }`, and that the script ends with `await context.close()`
  before `browser.close()`. Without that close, the HAR is never written.

To refresh the recording later: `TANK_REC_USER=... TANK_REC_PASSWORD=... node <name>.js`, then continue from
"Check" with the new HAR.

## Check

1. Call `analyze_script` with `har_file`. From it, show the user:
   - the hosts, by kind. Ask about every `other` host: keep it, or remove it (it becomes `remove_hosts`).
   - how many requests are third-party services and static assets.
   - the `sensitive` keys (names only).
   - the number of requests, so the user can see the journey was captured. A handful of requests, or none from the
     app's own host, means the recording failed: go back to Capture.
2. Call `prepare_har` with `dry_run: true` and the user's choices. The defaults remove third-party services, static
   assets and recorded cookies, and replace credentials with variables. Keep static assets
   (`remove_static: false`) only if the user wants the load test to fetch them; most don't, because a browser
   caches them.
3. Show the user a short summary: entries before and after, what is removed, the variables credentials become, and
   anything in `credentialsNotReplaced`. For `authorizationHeaders`:
   - **A token the app got from its login:** keep it. `tank-filter` correlates it after the import.
   - **A fixed API key:** set `redact_authorization: true`.
4. On the user's yes, call `prepare_har` again without `dry_run`. It writes `<name>.prepared.har` beside the
   original, and never changes the original.

## Import

Call `import_recording` with the prepared file's `file_path`, `name` and `product_name`. If the user has standard
filters for this product, pass their ids as `filter_ids`, in order. For a filter group, read its filter ids with
`get_filter_group`. To replace an existing script's steps with a new recording, pass `overwrite_script_id`: it is
snapshotted first.

## Report

End with:

- **The new script's id and name**, and how many steps it has (`get_script_steps`).
- **Variables to set** in the project or a data file: each credential variable from `prepare_har` (such as
  `password`), with its recorded key. Never print the recorded value. For a load test with many users, suggest a
  data file of test accounts.
- **Files**: the original HAR's path, with a suggestion to delete it once the script works, since it still holds
  the recorded secrets. Also the prepared HAR's path and, for Playwright, the script's path.
- **Next**: run `tank-filter` on the new script (host variables, headers, correlations), then `tank-debug` to
  replay it until it passes.
