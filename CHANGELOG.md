# 5.2.7 (Wed Dec 23 2026)

#### 🐛 Bug Fix

- Bump org.apache.httpcomponents.client5:httpclient5 from 5.6.3 to 5.6.4 [#608](https://github.com/intuit/Tank/pull/608) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.6 (Wed Dec 23 2026)

#### 🐛 Bug Fix

- Bump org.apache.tomcat:tomcat-catalina from 11.0.27 to 11.0.29 [#606](https://github.com/intuit/Tank/pull/606) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump vite from 8.3.3 to 8.4.4 in /web/web_react [#605](https://github.com/intuit/Tank/pull/605) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.5 (Fri Dec 11 2026)

#### 🐛 Bug Fix

- refactor: route agent VM operations through an EnvironmentFactory [#602](https://github.com/intuit/Tank/pull/602) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- fix: use rounded-corner Tank icon for desktop tools [#601](https://github.com/intuit/Tank/pull/601) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.4 (Wed Dec 09 2026)

#### 🐛 Bug Fix

- feat: modernize Agent Debugger look with FlatLaf, themes and SVG icons [#545](https://github.com/intuit/Tank/pull/545) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.3 (Wed Dec 09 2026)

#### 🐛 Bug Fix

- fix: restrict what scripts can reach and stop runaway scripts [#600](https://github.com/intuit/Tank/pull/600) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.2 (Wed Dec 09 2026)

#### 🐛 Bug Fix

- fix: let scripts pass numbers and booleans to Java String parameters under GraalJS [#599](https://github.com/intuit/Tank/pull/599) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.1 (Tue Dec 08 2026)

#### 🐛 Bug Fix

- test: expect WebSocket steps from the HAR import integration tests [#598](https://github.com/intuit/Tank/pull/598) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.2.0 (Tue Dec 08 2026)

#### 🚀 Enhancement

- feat: record and replay WebSocket sessions [#592](https://github.com/intuit/Tank/pull/592) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.1.4 (Tue Dec 08 2026)

#### 🐛 Bug Fix

- fix: stop agents holding a parsed JSON tree and a second body copy per user [#597](https://github.com/intuit/Tank/pull/597) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- fix: agent hang on starter failure, and AWS client churn in results reporting [#596](https://github.com/intuit/Tank/pull/596) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.1.3 (Fri Dec 04 2026)

#### 🐛 Bug Fix

- fix: share one GraalVM engine across JS logic steps and close each context [#594](https://github.com/intuit/Tank/pull/594) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- feat: plot EC2 CPUUtilization for agent CPU and launch agents with detailed monitoring [#595](https://github.com/intuit/Tank/pull/595) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Say why a recording could not be read, and add HAR upload integration tests [#593](https://github.com/intuit/Tank/pull/593) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.1.2 (Tue Dec 01 2026)

#### 🐛 Bug Fix

- Import a browser HAR as a script recording [#590](https://github.com/intuit/Tank/pull/590) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.1.1 (Tue Dec 01 2026)

#### 🐛 Bug Fix

- Smaller dependency fixes (Groovy 4, drop exp4j and jsr305, SLF4J binding) [#589](https://github.com/intuit/Tank/pull/589) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump react-router from 8.4.0 to 8.5.1 in /web/web_react [#591](https://github.com/intuit/Tank/pull/591) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.1.0 (Tue Nov 24 2026)

#### 🚀 Enhancement

- Nashorn to GraalVM Migration [#458](https://github.com/intuit/Tank/pull/458) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🐛 Bug Fix

- Remove committed keys and require the agent token on HTTP agent commands [#587](https://github.com/intuit/Tank/pull/587) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🏠 Internal

- Remove dead build configuration and resolve everything from Maven Central [#588](https://github.com/intuit/Tank/pull/588) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.8 (Thu Nov 19 2026)

#### 🐛 Bug Fix

- Agent Tracker: failures breakdown and per-agent users charts [#585](https://github.com/intuit/Tank/pull/585) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.7 (Thu Nov 19 2026)

#### 🐛 Bug Fix

- Keep track of agents that register, and keep up with their status reports [#586](https://github.com/intuit/Tank/pull/586) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.6 (Tue Nov 17 2026)

#### 🐛 Bug Fix

- Read the job list in one query instead of loading every job [#584](https://github.com/intuit/Tank/pull/584) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.5 (Tue Nov 17 2026)

#### 🐛 Bug Fix

- Controller and agent fixes from QA trace review [#583](https://github.com/intuit/Tank/pull/583) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.4 (Tue Nov 17 2026)

#### 🐛 Bug Fix

- Start every user in a linear "run until loops complete" ramp [#582](https://github.com/intuit/Tank/pull/582) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.3 (Fri Nov 13 2026)

#### 🐛 Bug Fix

- Fix all-in-one.sh, the controller CloudFormation template, and standalone agents [#581](https://github.com/intuit/Tank/pull/581) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 📝 Documentation

- Consolidate documentation into the MkDocs site and publish it from CI [#580](https://github.com/intuit/Tank/pull/580) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.2 (Fri Nov 13 2026)

#### 🐛 Bug Fix

- Move to CDI 5.0 and Weld 7.0, and drop Soteria [#579](https://github.com/intuit/Tank/pull/579) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.1 (Thu Nov 12 2026)

#### 🐛 Bug Fix

- Drop dependencies the build ships but doesn't need [#577](https://github.com/intuit/Tank/pull/577) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Stop concurrent support-files requests from truncating each other's download [#576](https://github.com/intuit/Tank/pull/576) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Fix ActionProducerTest for the Apache HttpClient 5 client choices [#578](https://github.com/intuit/Tank/pull/578) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 5.0.0 (Thu Nov 12 2026)

#### 💥 Breaking Change

- Serve the React UI at the root and move the JSF UI to /classic [#575](https://github.com/intuit/Tank/pull/575) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🐛 Bug Fix

- Trace controller background work that showed up as client-originated in X-Ray [#574](https://github.com/intuit/Tank/pull/574) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.8 (Tue Nov 10 2026)

#### 🐛 Bug Fix

- Gate logRequest() behind debugger-only mode to reduce agent overhead [#456](https://github.com/intuit/Tank/pull/456) (zakaria_kofiro@intuit.com [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick) [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 3

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.7.7 (Tue Nov 10 2026)

#### 🐛 Bug Fix

- React UI: explain pause actions, add Edit script button to filters [#573](https://github.com/intuit/Tank/pull/573) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Stop GenericXMLHandlerTest rewriting the tt.xml fixture [#572](https://github.com/intuit/Tank/pull/572) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump mkdocs-material from 8.2.13 to 9.7.7 [#509](https://github.com/intuit/Tank/pull/509) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.6 (Mon Nov 09 2026)

#### 🐛 Bug Fix

- Show agent CPU, memory and JVM metrics from CloudWatch in the React Agent Tracker [#570](https://github.com/intuit/Tank/pull/570) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump org.apache.httpcomponents.client5:httpclient5 from 5.6.1 to 5.6.3 [#571](https://github.com/intuit/Tank/pull/571) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.5 (Mon Nov 09 2026)

#### 🐛 Bug Fix

- Replace Apache HttpClient 3.1 with Apache HttpClient 5 [#542](https://github.com/intuit/Tank/pull/542) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.4 (Fri Nov 06 2026)

#### 🐛 Bug Fix

- Raise agent unit test coverage to 94% and fix the bugs it found [#568](https://github.com/intuit/Tank/pull/568) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Raise agent debugger test coverage to 94% and fix the bugs it found [#569](https://github.com/intuit/Tank/pull/569) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.3 (Fri Nov 06 2026)

#### 🐛 Bug Fix

- Fix LOB column mappings and upgrade Hibernate to 7.4.14 [#566](https://github.com/intuit/Tank/pull/566) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Read job statuses and user names without loading entities; subselect queue jobs [#567](https://github.com/intuit/Tank/pull/567) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.2 (Thu Nov 05 2026)

#### 🐛 Bug Fix

- Bump dependencies and plugins to latest patch/minor releases [#565](https://github.com/intuit/Tank/pull/565) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Acknowledge a WS kill command before the agent exits [#563](https://github.com/intuit/Tank/pull/563) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.1 (Thu Nov 05 2026)

#### 🐛 Bug Fix

- Bump tools.jackson.core:jackson-databind from 3.2.2 to 3.2.3 in /test_support [#564](https://github.com/intuit/Tank/pull/564) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.7.0 (Thu Nov 05 2026)

#### 🚀 Enhancement

- Migration Jackson 2.x to 3.x [#454](https://github.com/intuit/Tank/pull/454) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.19 (Wed Nov 04 2026)

#### 🐛 Bug Fix

- Fix script XML parse error and NPEs on not-found paths [#562](https://github.com/intuit/Tank/pull/562) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Use AWS SDK IMDS client in AmazonUtil [#561](https://github.com/intuit/Tank/pull/561) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.18 (Wed Nov 04 2026)

#### 🐛 Bug Fix

- Move controller tracing from the X-Ray SDK to OpenTelemetry (ADOT) [#548](https://github.com/intuit/Tank/pull/548) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.17 (Wed Nov 04 2026)

#### 🐛 Bug Fix

- React UI: create, edit and test external scripts [#559](https://github.com/intuit/Tank/pull/559) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.16 (Tue Nov 03 2026)

#### 🐛 Bug Fix

- Agent Tracker: keep the timeline to its window; break out Regions by availability zone [#555](https://github.com/intuit/Tank/pull/555) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Record the caller on X-Ray traces for REST calls [#558](https://github.com/intuit/Tank/pull/558) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Add script-engines profile for Groovy and JRuby runtimes [#560](https://github.com/intuit/Tank/pull/560) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.15 (Tue Nov 03 2026)

#### 🐛 Bug Fix

- Remove unused Maven dependencies [#557](https://github.com/intuit/Tank/pull/557) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Agent Debugger: use RSyntaxTextArea from Maven instead of a vendored copy [#556](https://github.com/intuit/Tank/pull/556) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.14 (Mon Nov 02 2026)

#### 🐛 Bug Fix

- Address deprecations, remove unused imports, simplify test assertions [#554](https://github.com/intuit/Tank/pull/554) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.13 (Fri Oct 30 2026)

#### 🐛 Bug Fix

- React UI: close the remaining JSF parity gaps [#535](https://github.com/intuit/Tank/pull/535) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Raise tank-vm-manager unit test line coverage to 98.6% [#553](https://github.com/intuit/Tank/pull/553) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 📝 Documentation

- Turn the React UI home page into a feature overview [#552](https://github.com/intuit/Tank/pull/552) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.12 (Thu Oct 29 2026)

#### 🐛 Bug Fix

- Fix REST 500s, S3 zip uploads, rounded-time save conflicts and stale ITs [#551](https://github.com/intuit/Tank/pull/551) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Stop the CodeBuild cache from growing with every build [#549](https://github.com/intuit/Tank/pull/549) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.11 (Wed Oct 28 2026)

#### 🐛 Bug Fix

- Send settings.xml during startup WS bootstrap, before the harness starts [#550](https://github.com/intuit/Tank/pull/550) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.10 (Wed Oct 28 2026)

#### 🐛 Bug Fix

- Let agents keep connections from several controllers at once [#541](https://github.com/intuit/Tank/pull/541) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.9 (Tue Oct 27 2026)

#### 🐛 Bug Fix

- fix: trace background AWS calls instead of dropping X-Ray context [#544](https://github.com/intuit/Tank/pull/544) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump undici from 8.11.2 to 8.12.3 in /web/web_react [#547](https://github.com/intuit/Tank/pull/547) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.8 (Tue Oct 27 2026)

#### 🐛 Bug Fix

- fix: cut agent launch latency when starting multi-region jobs [#546](https://github.com/intuit/Tank/pull/546) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.7 (Tue Oct 27 2026)

#### 🐛 Bug Fix

- Stop the job queue trees loading every queue's whole job history [#539](https://github.com/intuit/Tank/pull/539) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.6 (Wed Oct 21 2026)

#### 🐛 Bug Fix

- fix: push agent files over WebSocket on HTTP/1.1 to stop direct memory OOM [#538](https://github.com/intuit/Tank/pull/538) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.5 (Mon Oct 19 2026)

#### 🐛 Bug Fix

- fix: request and decode gzip responses in REST clients [#536](https://github.com/intuit/Tank/pull/536) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.4 (Fri Oct 16 2026)

#### 🐛 Bug Fix

- feat: add --headless debugger mode and /v2/tools downloads (SRE-39128) [#533](https://github.com/intuit/Tank/pull/533) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.6.3 (Wed Oct 14 2026)

#### 🐛 Bug Fix

- Upgrade to Spring Framework 7.0.9 for CVE-2026-47884 and CVE-2026-47890 [#532](https://github.com/intuit/Tank/pull/532) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.2 (Wed Oct 14 2026)

#### 🐛 Bug Fix

- React UI: match JSF table text, post-login page, project width, job columns [#531](https://github.com/intuit/Tank/pull/531) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.1 (Fri Oct 09 2026)

#### 🐛 Bug Fix

- React UI: tables fill the window; rename Job queue to Agent Tracker [#530](https://github.com/intuit/Tank/pull/530) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Add integration tests for the React migration REST endpoints (phases 1-7) [#527](https://github.com/intuit/Tank/pull/527) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.6.0 (Thu Oct 08 2026)

#### 🚀 Enhancement

- Add a React UI for every Tank section, served from tank.war under /app [#529](https://github.com/intuit/Tank/pull/529) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.8 (Tue Oct 06 2026)

#### 🐛 Bug Fix

- fix: re-adopt running WS agents after controller restart (SRE-39861) [#526](https://github.com/intuit/Tank/pull/526) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.5.7 (Tue Oct 06 2026)

#### 🐛 Bug Fix

- Bump com.fasterxml.jackson.core:jackson-databind from 2.22.1 to 2.22.3 in /test_support [#515](https://github.com/intuit/Tank/pull/515) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump org.bouncycastle:bcprov-jdk18on from 1.84 to 1.85 in /proxy-parent/owasp-proxy [#511](https://github.com/intuit/Tank/pull/511) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.6 (Mon Oct 05 2026)

#### 🐛 Bug Fix

- Add admin REST endpoints for users, groups, logs and log level (React migration phase 7) [#525](https://github.com/intuit/Tank/pull/525) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.5 (Mon Oct 05 2026)

#### 🐛 Bug Fix

- Add filter and filter group editor REST endpoints (React migration phase 6) [#524](https://github.com/intuit/Tank/pull/524) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Add script editor REST endpoints (React migration phase 5) [#523](https://github.com/intuit/Tank/pull/523) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.4 (Fri Oct 02 2026)

#### 🐛 Bug Fix

- Add data file paging, batch upload, preview and bulk delete REST endpoints (React migration phase 4) [#522](https://github.com/intuit/Tank/pull/522) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.3 (Fri Oct 02 2026)

#### 🐛 Bug Fix

- Add job queue, live job tree and job control REST endpoints (React migration phase 3) [#521](https://github.com/intuit/Tank/pull/521) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Fix SSO return path and callback handling, and build number overflow [#520](https://github.com/intuit/Tank/pull/520) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.2 (Fri Oct 02 2026)

#### 🐛 Bug Fix

- Add project editor REST endpoints (React migration phase 2) [#519](https://github.com/intuit/Tank/pull/519) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.1 (Thu Oct 01 2026)

#### 🐛 Bug Fix

- Add session, current user and reference data REST endpoints (React migration phase 1) [#518](https://github.com/intuit/Tank/pull/518) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.5.0 (Wed Sep 30 2026)

#### 🚀 Enhancement

- Enforce REST authorization and harden auth (React migration phase 0) [#517](https://github.com/intuit/Tank/pull/517) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.4.7 (Tue Sep 29 2026)

#### 🐛 Bug Fix

- feat: support OR response validation (SRE-39831) [#516](https://github.com/intuit/Tank/pull/516) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### 📝 Documentation

- Add CODEOWNERS [#514](https://github.com/intuit/Tank/pull/514) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 3

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.4.6 (Thu Sep 24 2026)

#### 🐛 Bug Fix

- feat: add last substring response extraction (SRE-39717) [#513](https://github.com/intuit/Tank/pull/513) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.4.5 (Mon Sep 21 2026)

#### 🐛 Bug Fix

- JDK httpclient rewrite [#510](https://github.com/intuit/Tank/pull/510) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.4.4 (Mon Sep 21 2026)

#### 🐛 Bug Fix

- fix: restore substring body extraction (SRE-39717) [#512](https://github.com/intuit/Tank/pull/512) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.4.3 (Wed Sep 09 2026)

#### 🐛 Bug Fix

- Bump org.apache.tomcat:tomcat-catalina from 11.0.24 to 11.0.25 [#507](https://github.com/intuit/Tank/pull/507) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### Authors: 1

- [@dependabot[bot]](https://github.com/dependabot[bot])

---

# 4.4.2 (Tue Sep 01 2026)

#### 🐛 Bug Fix

- Performance Optimizations on Agent Threads [#506](https://github.com/intuit/Tank/pull/506) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.4.1 (Tue Aug 25 2026)

#### 🐛 Bug Fix

- Optimize FunctionHandler.java [#505](https://github.com/intuit/Tank/pull/505) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.4.0 (Sat Aug 22 2026)

#### 🚀 Enhancement

- Java21 & Virtual Threads [#504](https://github.com/intuit/Tank/pull/504) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.3.11 (Fri Jul 31 2026)

#### 🐛 Bug Fix

- [SRE-39121] fix job configuration copying and UI validation [#503](https://github.com/intuit/Tank/pull/503) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.10 (Thu Jul 30 2026)

#### 🐛 Bug Fix

- Add load test flow system tests [#502](https://github.com/intuit/Tank/pull/502) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.9 (Mon Jul 27 2026)

#### 🐛 Bug Fix

- [SRE-39090] Preserve nonlinear workload selection during job creation [#501](https://github.com/intuit/Tank/pull/501) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.8 (Wed Jul 22 2026)

#### 🐛 Bug Fix

- Fix startAgent.sh delivery during WebSocket bootstrap [#500](https://github.com/intuit/Tank/pull/500) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.7 (Tue Jul 21 2026)

#### 🐛 Bug Fix

- AWS SDK Consistency Cleanup [#499](https://github.com/intuit/Tank/pull/499) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.3.6 (Fri Jul 17 2026)

#### 🐛 Bug Fix

- Improve Admin Log Viewer with reliable streaming and investigation workspace [#498](https://github.com/intuit/Tank/pull/498) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.5 (Wed Jul 15 2026)

#### 🐛 Bug Fix

- Update XMLHandler [#438](https://github.com/intuit/Tank/pull/438) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.3.4 (Tue Jul 14 2026)

#### 🐛 Bug Fix

- Fix WS agent bootstrap and terminate agents after graceful STOP [#494](https://github.com/intuit/Tank/pull/494) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.3 (Tue Jul 14 2026)

#### 🐛 Bug Fix

- Expand filter group API responses with group membership [#497](https://github.com/intuit/Tank/pull/497) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.2 (Mon Jul 13 2026)

#### 🐛 Bug Fix

- Add Internal Filters API support [#496](https://github.com/intuit/Tank/pull/496) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.3.1 (Wed Jul 08 2026)

#### 🐛 Bug Fix

- Library Updates [#495](https://github.com/intuit/Tank/pull/495) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 1

- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.3.0 (Mon Jul 06 2026)

#### 🚀 Enhancement

- [SRE-38860] Accelerate WebSocket transfer via HTTP/2 (RFC 8441) migration [#493](https://github.com/intuit/Tank/pull/493) ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### 🔩 Dependency Updates

- Bump com.fasterxml.jackson.core:jackson-databind from 2.18.3 to 2.22.0 in /test_support [#490](https://github.com/intuit/Tank/pull/490) ([@dependabot[bot]](https://github.com/dependabot[bot]) [@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.2.12 (Mon Jun 29 2026)

#### 🐛 Bug Fix

- fix: optimize WS file transfer with binary frames and larger chunks [#482](https://github.com/intuit/Tank/pull/482) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.2.11 (Mon Jun 29 2026)

#### 🐛 Bug Fix

- Fix apiharness logging config packaging [#489](https://github.com/intuit/Tank/pull/489) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.2.10 (Wed May 27 2026)

#### 🐛 Bug Fix

- nit: missing updated test failing build for deleted status change [#488](https://github.com/intuit/Tank/pull/488) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.2.9 (Wed May 27 2026)

#### 🐛 Bug Fix

- Follow-up PR: Restore Created-only delete eligibility for soft-deleted jobs [#487](https://github.com/intuit/Tank/pull/487) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.2.8 (Wed May 27 2026)

#### 🐛 Bug Fix

- fix: prevent zombie jobs from starting after deletion [#465](https://github.com/intuit/Tank/pull/465) (zakaria_kofiro@intuit.com [@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))

#### Authors: 2

- Zakaria Kofiro ([@Zakaria-Kofiro](https://github.com/Zakaria-Kofiro))
- zkofiro (zakaria_kofiro@intuit.com)

---

# 4.2.7 (Tue May 26 2026)

#### 🐛 Bug Fix

- Bump org.apache.tomcat:tomcat-catalina from 11.0.21 to 11.0.22 [#484](https://github.com/intuit/Tank/pull/484) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### ⚠️ Pushed to `master`

- Merge remote-tracking branch 'origin/master' ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Revert: Run workflows release on PR merge only. ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Run workflows release on PR merge only. ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

---

# 4.2.6 (Wed May 20 2026)

#### 🐛 Bug Fix

- Bump org.apache.commons:commons-configuration2 from 2.13.0 to 2.15.0 [#486](https://github.com/intuit/Tank/pull/486) ([@dependabot[bot]](https://github.com/dependabot[bot]))

#### ⚠️ Pushed to `master`

- Merge remote-tracking branch 'origin/master' ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- request secret at pull time ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- update maven goals ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- gitignore node files ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Update auto workflow ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
- Prep Snapshot 4.2.6 ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))

#### Authors: 2

- [@dependabot[bot]](https://github.com/dependabot[bot])
- Kevin McGoldrick ([@kevin-mcgoldrick](https://github.com/kevin-mcgoldrick))
