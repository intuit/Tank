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
}
