package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.intuit.tank.mcp.FakeTank.Response;
import com.intuit.tank.mcp.TankTools.Result;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public class TankToolsTest {

    private static final String TOKEN = "secret-token-123";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private FakeTank tank;
    private TankTools tools;
    private final AtomicReference<String> script = new AtomicReference<>();

    @TempDir
    Path home;

    @BeforeEach
    public void start() throws Exception {
        tank = new FakeTank();
        script.set(json("{'id':7,'name':'s','modified':'2026-12-01T00:00:00Z','permissions':{'edit':true,'delete':true},"
                + "'steps':[{'uuid':'a','type':'request','method':'GET','url':'https://prod/a'},"
                + "{'uuid':'b','type':'request','method':'POST','url':'https://prod/b'}]}").toString());
        // a stateful script: PUT replaces it and bumps modified
        tank.on("GET /v2/scripts/7/steps", r -> new Response(200, script.get()));
        tank.on("PUT /v2/scripts/7/steps", r -> {
            ObjectNode doc = (ObjectNode) mapper.readTree(r.body());
            doc.put("modified", "2026-12-02T00:00:00Z");
            script.set(doc.toString());
            return new Response(200, script.get());
        });
        tools = new TankTools(new TankApi(tank.url(), TOKEN, mapper),
                new SnapshotStore(home.resolve("snapshots"), mapper), home.resolve("downloads"), mapper);
    }

    @AfterEach
    public void stop() {
        tank.close();
    }

    private JsonNode json(String s) {
        return mapper.readTree(s.replace('\'', '"'));
    }

    private JsonNode ok(String tool, String args) {
        Result result = tools.call(tool, json(args));
        assertFalse(result.isError(), result.error());
        return result.json();
    }

    @Test
    public void everyRequestCarriesTheBearerToken() {
        ok("get_script_steps", "{'script_id':7}");
        assertEquals("Bearer " + TOKEN, tank.requests.get(0).authorization());
    }

    @Test
    public void summaryListsStepsWithModified() {
        JsonNode out = ok("get_script_steps", "{'script_id':7}");
        assertEquals(2, out.get("stepCount").asInt());
        assertEquals("2026-12-01T00:00:00Z", out.get("modified").asString());
        assertEquals("https://prod/b", out.get("steps").get(1).get("target").asString());
        assertFalse(out.get("steps").get(0).has("requestheaders"));
    }

    @Test
    public void fullViewReturnsTheRequestedRange() {
        JsonNode out = ok("get_script_steps", "{'script_id':7,'view':'full','from':2}");
        assertEquals(1, out.get("steps").size());
        assertEquals("POST", out.get("steps").get(0).get("method").asString());
    }

    @Test
    public void editSnapshotsBeforeSavingAndReturnsADiff() throws Exception {
        String original = script.get();
        JsonNode out = ok("edit_script_steps", "{'script_id':7,'modified':'2026-12-01T00:00:00Z',"
                + "'set':[{'uuid':'a','fields':{'url':'#{host}/a'}}],'delete':['b']}");

        Path snapshot = Path.of(out.get("snapshot").asString());
        assertEquals(mapper.readTree(original), mapper.readTree(Files.readString(snapshot)));
        assertTrue(snapshot.startsWith(home.resolve("snapshots").resolve("7")));
        assertEquals("2026-12-02T00:00:00Z", out.get("modified").asString());
        assertEquals(2, out.get("diff").get("changedSteps").asInt());

        JsonNode put = mapper.readTree(tank.requests("PUT", "/v2/scripts/7/steps").get(0).body());
        assertEquals(1, put.get("steps").size());
        assertEquals("#{host}/a", put.get("steps").get(0).get("url").asString());
        assertEquals("2026-12-01T00:00:00Z", put.get("modified").asString(), "PUT sends the modified it read");
        assertFalse(put.has("permissions"));
    }

    @Test
    public void editWithAStaleModifiedIsRefusedWithoutSaving() {
        Result result = tools.call("edit_script_steps", json("{'script_id':7,'modified':'2020-01-01T00:00:00Z','delete':['b']}"));
        assertTrue(result.isError());
        assertTrue(result.error().contains("read it again"), result.error());
        assertTrue(tank.requests("PUT", "/v2/scripts/7/steps").isEmpty());
    }

    @Test
    public void aConflictFromTankIsReportedAsRetryable() {
        tank.on("PUT /v2/scripts/7/steps", 409, "changed by someone else");
        Result result = tools.call("edit_script_steps", json("{'script_id':7,'delete':['b']}"));
        assertTrue(result.isError());
        assertTrue(result.error().contains("409"), result.error());
        assertTrue(result.error().contains("read it again"), result.error());
    }

    @Test
    public void restorePutsTheSnapshotBackAndSnapshotsTheCurrentVersion() {
        String original = script.get();
        JsonNode edit = ok("edit_script_steps", "{'script_id':7,'delete':['b']}");

        JsonNode restore = ok("restore_script_snapshot", "{'snapshot_path':'" + edit.get("snapshot").asString() + "'}");

        assertEquals(mapper.readTree(original).get("steps"), mapper.readTree(script.get()).get("steps"));
        assertFalse(restore.get("snapshot").asString().equals(edit.get("snapshot").asString()));
    }

    @Test
    public void restoreRefusesFilesOutsideTheSnapshotDirectory() throws Exception {
        Path outside = home.resolve("evil.json");
        Files.writeString(outside, script.get());
        Result result = tools.call("restore_script_snapshot", json("{'snapshot_path':'" + outside + "'}"));
        assertTrue(result.isError());
        assertTrue(tank.requests("PUT", "/v2/scripts/7/steps").isEmpty());
    }

    @Test
    public void theTokenNeverAppearsInAnError() {
        tank.on("GET /v2/projects/1", r -> new Response(500, "bad auth header: " + r.authorization()));
        Result result = tools.call("get_project", json("{'project_id':1}"));
        assertTrue(result.isError());
        assertFalse(result.error().contains(TOKEN), result.error());
        assertTrue(result.error().contains("<token>"));
    }

    @Test
    public void previewFiltersPostsTheStepsAndNeverSaves() {
        tank.on("POST /v2/scripts/steps/apply-filters", 200, json("{'changed':1,'steps':["
                + "{'uuid':'a','type':'request','method':'GET','url':'#{host}/a'},"
                + "{'uuid':'b','type':'request','method':'POST','url':'https://prod/b'}]}").toString());

        JsonNode out = ok("preview_filters", "{'script_id':7,'filter_ids':[3,4]}");

        assertFalse(out.get("saved").asBoolean());
        assertEquals(1, out.get("diff").get("changedSteps").asInt());
        JsonNode body = mapper.readTree(tank.requests("POST", "/v2/scripts/steps/apply-filters").get(0).body());
        assertEquals("[3,4]", body.get("filterIds").toString());
        assertEquals(2, body.get("steps").size());
        assertTrue(tank.requests("PUT", "/v2/scripts/7/steps").isEmpty());
    }

    @Test
    public void replaceWithSaveSavesAndWithoutOnlyPreviews() {
        tank.on("POST /v2/scripts/steps/replace", 200, json("{'changed':1,'steps':["
                + "{'uuid':'a','type':'request','method':'GET','url':'#{host}/a'},"
                + "{'uuid':'b','type':'request','method':'POST','url':'https://prod/b'}]}").toString());

        assertFalse(ok("replace_in_steps", "{'script_id':7,'query':'prod','replacement':'#{host}'}").get("saved").asBoolean());
        assertTrue(tank.requests("PUT", "/v2/scripts/7/steps").isEmpty());

        JsonNode saved = ok("replace_in_steps", "{'script_id':7,'query':'prod','replacement':'#{host}','sections':['host'],'save':true}");
        assertTrue(saved.get("saved").asBoolean());
        assertTrue(saved.has("snapshot"));
        JsonNode body = mapper.readTree(tank.requests("POST", "/v2/scripts/steps/replace").get(1).body());
        assertEquals("[\"host\"]", body.get("sections").toString());
    }

    @Test
    public void applyFiltersSnapshotsThenAppliesAndDiffs() {
        tank.on("POST /v2/filters/apply-filters/7", r -> {
            script.set(script.get().replace("https://prod/a", "#{host}/a"));
            return new Response(200, "Filters applied");
        });

        JsonNode out = ok("apply_filters_to_script", "{'script_id':7,'filter_group_ids':[2]}");

        assertEquals("Filters applied", out.get("message").asString());
        assertTrue(Files.exists(Path.of(out.get("snapshot").asString())));
        assertEquals(1, out.get("diff").get("changedSteps").asInt());
        JsonNode body = mapper.readTree(tank.requests("POST", "/v2/filters/apply-filters/7").get(0).body());
        assertEquals("7", body.get("scriptId").asString());
        assertEquals("[2]", body.get("filterGroupIds").toString());
    }

    @Test
    public void applyFiltersNeedsSomethingToApply() {
        assertTrue(tools.call("apply_filters_to_script", json("{'script_id':7}")).isError());
    }

    @Test
    public void importRecordingUploadsTheFileWithItsOptions() throws Exception {
        Path har = home.resolve("flow.har");
        Files.writeString(har, "{\"log\":{\"entries\":[]}}");
        tank.on("POST /v2/scripts", 201, "{\"id\":\"9\",\"name\":\"flow\"}");

        JsonNode out = ok("import_recording", "{'file_path':'" + har + "','name':'my flow','filter_ids':[1,2]}");

        assertEquals("9", out.get("created").get("id").asString());
        FakeTank.Request upload = tank.requests("POST", "/v2/scripts").get(0);
        assertTrue(upload.contentType().startsWith("multipart/form-data"));
        assertTrue(upload.body().contains("{\"log\":{\"entries\":[]}}"));
        assertTrue(upload.query().contains("recording"), upload.query());
        assertTrue(upload.query().contains("name=my+flow"), upload.query());
        assertTrue(upload.query().contains("filterIds=1&filterIds=2"), upload.query());
    }

    @Test
    public void createFilterRefusesAnId() {
        Result result = tools.call("create_filter", json("{'filter':{'id':3,'name':'x'}}"));
        assertTrue(result.isError());
        assertTrue(tank.requests.isEmpty());
    }

    @Test
    public void downloadSavesTheHarnessXml() throws Exception {
        tank.on("GET /v2/scripts/harness/download/7", 200, "<workload/>");
        JsonNode out = ok("download_script", "{'script_id':7,'format':'harness'}");
        assertEquals("<workload/>", Files.readString(Path.of(out.get("path").asString())));
    }

    @Test
    public void validateDropsTheHtmlCopy() {
        tank.on("POST /v2/scripts/steps/validate", 200, "{\"warnings\":[\"w\"],\"detailsHtml\":\"<p>w</p>\"}");
        JsonNode out = ok("validate_script", "{'script_id':7}");
        assertEquals("w", out.get("warnings").get(0).asString());
        assertFalse(out.has("detailsHtml"));
    }

    @Test
    public void missingArgumentsAndUnknownToolsAreErrors() {
        assertTrue(tools.call("get_script_steps", json("{}")).error().contains("script_id is required"));
        assertTrue(tools.call("nope", json("{}")).isError());
    }

    @Test
    public void unreachableTankSaysToCheckTheUrl() {
        tank.close();
        Result result = tools.call("list_filters", json("{}"));
        assertTrue(result.error().contains("TANK_URL"), result.error());
    }

    @Test
    public void listProjectsSendsPagingAndQuery() {
        tank.on("GET /v2/projects", 200, "{\"items\":[],\"total\":0,\"page\":0,\"size\":50}");
        ok("list_projects", "{'query':'UC1 PROD'}");
        assertEquals("page=0&size=50&q=UC1+PROD", tank.requests("GET", "/v2/projects").get(0).query());
    }

    // ---------------------------------------------------------------- analysis and correlation

    private static final String JWT = "eyJhbGciOiJIUzI1NiJ9.payload.sig";

    /** Script 9: a login whose response hands out a token, a csrf header and a session cookie, then a call using them */
    private void loginScript() {
        AtomicReference<String> doc = new AtomicReference<>(json("{'id':9,'name':'login','modified':'2026-12-01T00:00:00Z','steps':["
                + "{'uuid':'login','type':'request','method':'POST','url':'https://app.example.com/api/login',"
                + "'hostname':'app.example.com','protocol':'https','simplePath':'/api/login','mimetype':'application/json',"
                + "'responseheaders':[{'key':'X-Csrf-Token','value':'Rotated456Token'}],"
                + "'responseCookies':[{'key':'SESSION','value':'s3ss10nV4lu3xyz'}]},"
                + "{'uuid':'profile','type':'request','method':'GET','url':'https://app.example.com/api/me?tok=" + JWT + "',"
                + "'hostname':'app.example.com','protocol':'https','simplePath':'/api/me','mimetype':'application/json',"
                + "'queryStrings':[{'key':'tok','value':'" + JWT + "'}],"
                + "'requestheaders':[{'key':'Authorization','value':'Bearer " + JWT + "'},"
                + "{'key':'X-Csrf-Token','value':'Rotated456Token'},{'key':'Cookie','value':'SESSION=s3ss10nV4lu3xyz'}],"
                + "'requestCookies':[{'key':'SESSION','value':'s3ss10nV4lu3xyz'}]}]}").toString());
        tank.on("GET /v2/scripts/9/steps", r -> new Response(200, doc.get()));
        tank.on("PUT /v2/scripts/9/steps", r -> {
            ObjectNode put = (ObjectNode) mapper.readTree(r.body());
            put.put("modified", "2026-12-02T00:00:00Z");
            doc.set(put.toString());
            return new Response(200, doc.get());
        });
        tank.on("GET /v2/scripts/9/steps/login/response", 200, "{\"data\":{\"token\":\"" + JWT + "\"}}");
        tank.on("GET /v2/scripts/9/steps/profile/response", 404, "no response");
    }

    private JsonNode correlation(JsonNode analysis, String variable) {
        for (JsonNode c : analysis.get("correlations")) {
            if (c.get("variable").asString().equals(variable)) {
                return c;
            }
        }
        return null;
    }

    @Test
    public void analyzeScriptReadsTheRecordedResponsesAndFindsCorrelations() {
        loginScript();
        JsonNode out = ok("analyze_script", "{'script_id':9}");
        assertEquals(2, out.get("responsesRead").asInt(), "a 404 counts as read and is no error");
        assertEquals(2, out.get("requestsWithoutValidation").asInt());

        JsonNode token = correlation(out, "token");
        assertEquals("login", token.get("source").get("uuid").asString());
        assertEquals("/data/token", token.get("source").get("lookup").asString());
        assertEquals("apply_correlation", token.get("applyWith").asString());
        assertEquals(2, token.get("useCount").asInt(), "the query string and the Authorization header");
        assertEquals("profile", token.get("uses").get(0).get("uuid").asString());

        assertEquals("headerAssignment", correlation(out, "X_Csrf_Token").get("assignment").get("type").asString());
        assertEquals(null, correlation(out, "SESSION"), "the cookie jar sends it back");
    }

    @Test
    public void analyzeScriptLimitsTheResponsesItReads() {
        loginScript();
        JsonNode out = ok("analyze_script", "{'script_id':9,'max_responses':0}");
        assertEquals(0, out.get("responsesRead").asInt());
        assertTrue(tank.requests("GET", "/v2/scripts/9/steps/login/response").isEmpty());
        assertEquals(null, correlation(out, "token"), "the token is only in a body it didn't read");
    }

    @Test
    public void analyzeTakesAHarFileOrAScriptButNotBoth() throws Exception {
        Path har = Files.writeString(home.resolve("rec.har"), json("{'log':{'entries':["
                + "{'request':{'method':'GET','url':'https://app.example.com/a','headers':[],'queryString':[],'cookies':[]},"
                + "'response':{'status':200,'headers':[],'cookies':[],'content':{'mimeType':'application/json','text':'{\\'id\\':\\'abc123def456\\'}'}}},"
                + "{'request':{'method':'GET','url':'https://app.example.com/b/abc123def456','headers':[],'queryString':[],'cookies':[]},"
                + "'response':{'status':200,'headers':[],'cookies':[],'content':{'mimeType':'text/plain'}}}]}}").toString());
        JsonNode out = ok("analyze_script", "{'har_file':'" + har + "'}");
        assertEquals(2, out.get("requests").asInt());
        assertEquals("/id", correlation(out, "id").get("source").get("lookup").asString());
        assertFalse(out.has("requestsWithoutValidation"), "a HAR has no validations to count");
        assertTrue(tank.requests.isEmpty(), "a HAR is analyzed without Tank");

        assertTrue(tools.call("analyze_script", json("{'script_id':9,'har_file':'" + har + "'}")).error().contains("exactly one"));
        assertTrue(tools.call("analyze_script", json("{}")).error().contains("exactly one"));
        assertTrue(tools.call("analyze_script", json("{'har_file':'/no/such.har'}")).error().contains("No such file"));
    }

    @Test
    public void suggestFiltersNeedsNoRecordedResponses() {
        loginScript();
        JsonNode out = ok("suggest_filters", "{'script_id':9,'product_name':'Widget'}");
        JsonNode host = out.get("filters").get(0).get("filter");
        assertEquals("app\\.example\\.com", host.get("conditions").get(0).get("value").asString());
        assertEquals("#{host}", host.get("actions").get(0).get("value").asString(), "one first-party host is just host");
        assertEquals("Widget", host.get("productName").asString());
        assertEquals("host", out.get("projectVariables").get(0).get("name").asString());
        assertTrue(tank.requests("GET", "/v2/scripts/9/steps/login/response").isEmpty());
        assertTrue(tank.requests("POST", "/v2/filters").isEmpty(), "drafts only");
    }

    @Test
    public void applyCorrelationDryRunReadsTheValueAndSavesNothing() {
        loginScript();
        JsonNode out = ok("apply_correlation", "{'script_id':9,'source_uuid':'login','location':'body','lookup':'/data/token',"
                + "'variable':'token','dry_run':true}");
        assertFalse(out.get("saved").asBoolean());
        assertEquals(3, out.get("replacements").asInt(), "url, query string value and Authorization header");
        assertFalse(out.get("value").asString().contains("sig"), "the value is only previewed");
        assertTrue(tank.requests("PUT", "/v2/scripts/9/steps").isEmpty());
        assertEquals(2, out.get("diff").get("changedSteps").asInt());
    }

    @Test
    public void applyCorrelationSnapshotsAddsTheAssignmentAndReplacesLaterUses() throws Exception {
        loginScript();
        JsonNode out = ok("apply_correlation", "{'script_id':9,'source_uuid':'login','lookup':'/data/token','variable':'token'}");
        assertTrue(Files.exists(Path.of(out.get("snapshot").asString())));
        assertTrue(out.get("snapshot").asString().contains("correlate-token"));

        JsonNode steps = mapper.readTree(tank.requests("PUT", "/v2/scripts/9/steps").get(0).body()).get("steps");
        JsonNode assignment = steps.get(0).get("responseData").get(0);
        assertEquals("token", assignment.get("key").asString());
        assertEquals("=/data/token", assignment.get("value").asString());
        assertEquals("bodyAssignment", assignment.get("type").asString());
        assertEquals("POST_REQUEST", assignment.get("phase").asString());
        assertEquals("https://app.example.com/api/me?tok=#{token}", steps.get(1).get("url").asString());
        assertEquals("Bearer #{token}", steps.get(1).get("requestheaders").get(0).get("value").asString());
        assertFalse(steps.get(1).toString().contains(JWT));

        // a second run updates the assignment instead of adding another, and finds nothing left to replace
        Result again = tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'login','lookup':'/data/token',"
                + "'variable':'token','value':'" + JWT + "'}"));
        assertTrue(again.error().contains("nothing to correlate"), again.error());
    }

    @Test
    public void applyCorrelationFromAResponseHeader() {
        loginScript();
        JsonNode out = ok("apply_correlation", "{'script_id':9,'source_uuid':'login','location':'header',"
                + "'lookup':'x-csrf-token','variable':'csrf','dry_run':true}");
        assertEquals(1, out.get("replacements").asInt());
        assertTrue(out.get("diff").toString().contains("headerAssignment"), out.get("diff").toString());
    }

    @Test
    public void aCookieIsLeftToTheCookieJar() {
        loginScript();
        Result result = tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'login','location':'cookie',"
                + "'lookup':'SESSION','variable':'session'}"));
        assertTrue(result.error().contains("nothing to correlate"), "neither the cookie nor the Cookie header is replaced");
        assertTrue(tank.requests("PUT", "/v2/scripts/9/steps").isEmpty());
    }

    @Test
    public void applyCorrelationRefusesBadInput() {
        loginScript();
        assertTrue(tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'nope','lookup':'/data/token',"
                + "'variable':'token'}")).error().contains("No step with uuid nope"));
        assertTrue(tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'login','lookup':'/data/token',"
                + "'variable':'1bad-name'}")).error().contains("letters, digits"));
        assertTrue(tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'login','lookup':'/data/missing',"
                + "'variable':'token'}")).error().contains("finds nothing"));
        assertTrue(tools.call("apply_correlation", json("{'script_id':9,'source_uuid':'profile','lookup':'/data/token',"
                + "'variable':'token'}")).error().contains("no recorded response"));
        assertTrue(tank.requests("PUT", "/v2/scripts/9/steps").isEmpty());
    }

    @Test
    public void prepareHarWritesACleanCopyBesideTheOriginal() throws Exception {
        String original = json("{'log':{'entries':[{'request':{'method':'POST','url':'https://app.example.com/login',"
                + "'headers':[{'name':'Cookie','value':'s=1'}],'queryString':[],'cookies':[],'postData':{'mimeType':"
                + "'application/json','text':'{\\'password\\':\\'pw\\'}'}},'response':{'status':200,'content':{}}},"
                + "{'request':{'method':'GET','url':'https://www.googletagmanager.com/gtm.js','headers':[],'queryString':[],"
                + "'cookies':[]},'response':{'status':200,'content':{'mimeType':'application/javascript'}}}]}}").toString();
        Path har = Files.writeString(home.resolve("Journey.HAR"), original);

        JsonNode dry = ok("prepare_har", "{'har_file':'" + har + "','dry_run':true}");
        assertFalse(dry.get("written").asBoolean());
        assertFalse(Files.exists(home.resolve("Journey.prepared.har")));

        JsonNode out = ok("prepare_har", "{'har_file':'" + har + "'}");
        Path written = Path.of(out.get("output").asString());
        assertEquals(home.resolve("Journey.prepared.har").toAbsolutePath(), written);
        JsonNode prepared = mapper.readTree(Files.readString(written));
        assertEquals(1, prepared.path("log").path("entries").size());
        assertTrue(prepared.toString().contains("#{password}"));
        assertEquals(original, Files.readString(har), "the original is untouched");
        assertTrue(tank.requests.isEmpty(), "nothing goes to Tank");

        assertTrue(tools.call("prepare_har", json("{'har_file':'" + har + "','out_file':'" + har + "'}")).error()
                .contains("original"));
    }
}
