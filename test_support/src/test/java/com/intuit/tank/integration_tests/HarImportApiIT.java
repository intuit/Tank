package com.intuit.tank.integration_tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Creating a script from a browser HAR through the recording upload (POST /v2/scripts?recording).
 * <p>
 * Sample_Browser.har has seven entries: four http(s) requests with a response, written out of start order, plus a
 * websocket handshake, a data: URL and a request that never got a response. The four are imported in start order,
 * followed by the websocket as a connect step and a close step; the other two are left out.
 */
public class HarImportApiIT extends BaseIT {

    private final List<Integer> createdScriptIds = new ArrayList<>();

    @AfterEach
    public void cleanup() {
        for (Integer id : createdScriptIds) {
            try {
                send("DELETE", "/v2/scripts/" + id, null);
            } catch (Exception e) {
                System.err.println("Failed to clean up script " + id + ": " + e.getMessage());
            }
        }
        createdScriptIds.clear();
    }

    private int uploadHar(String fileName, byte[] content, String extraQuery) throws Exception {
        String name = uniqueName("Har");
        HttpResponse<String> response = postFiles("/v2/scripts?recording&name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                + extraQuery, "file", Map.of(fileName, content));
        int id = Integer.parseInt(expect(201, response).get("scriptId").asString());
        createdScriptIds.add(id);
        return id;
    }

    /** The value a step holds in its data set under the key, or null. */
    private static String data(JsonNode step, String key) {
        for (JsonNode entry : step.get("data")) {
            if (key.equals(entry.get("key").asString())) {
                return entry.get("value").asString();
            }
        }
        return null;
    }

    @Test
    @Tag("integration")
    public void testHarUpload_importsHttpEntriesInStartOrder() throws Exception {
        int id = uploadHar("Sample_Browser.har", loadResourceFileAsBytes("testfiles/Sample_Browser.har"), "&productName=IT-Har");

        JsonNode script = expect(200, get("/v2/scripts/" + id + "/steps"));
        assertEquals("IT-Har", script.get("productName").asString());
        JsonNode steps = script.get("steps");
        assertEquals(6, steps.size(), "data: and no-response entries are left out: " + steps);

        // start order, not file order
        assertEquals("GET", steps.get(0).get("method").asString());
        assertEquals("http://shop.example.com/index.html", steps.get(0).get("url").asString());
        assertEquals("POST", steps.get(1).get("method").asString());
        assertEquals("http://shop.example.com/login", steps.get(1).get("url").asString());
        assertEquals("POST", steps.get(2).get("method").asString());
        assertEquals("https://shop.example.com:8443/api/cart?src=web&debug", steps.get(2).get("url").asString());
        assertEquals("shop.example.com", steps.get(2).get("hostname").asString());
        assertEquals("https://shop.example.com/logo.png", steps.get(3).get("url").asString());
        for (int i = 0; i < 4; i++) {
            assertEquals("request", steps.get(i).get("type").asString());
        }

        // the WebSocket entry has no recorded messages, so it becomes a connect step and a close step
        JsonNode connect = steps.get(4);
        assertEquals("websocket", connect.get("type").asString());
        assertEquals("connect", data(connect, "ws-action"));
        assertEquals("wss://shop.example.com/socket", connect.get("url").asString());
        JsonNode close = steps.get(5);
        assertEquals("websocket", close.get("type").asString());
        assertEquals("close", data(close, "ws-action"));
        assertEquals(data(connect, "ws-connection"), data(close, "ws-connection"), "Both steps name the same connection");

        for (int i = 0; i < steps.size(); i++) {
            assertEquals(i + 1, steps.get(i).get("stepIndex").asInt());
            assertFalse(steps.get(i).toString().contains("tracker.example.com"));
        }

        // text bodies are kept, the binary logo's is not
        String html = expect200Text("/v2/scripts/" + id + "/steps/" + steps.get(0).get("uuid").asString() + "/response");
        assertEquals("<html>hi</html>", html);
        HttpResponse<String> logo = get("/v2/scripts/" + id + "/steps/" + steps.get(3).get("uuid").asString() + "/response");
        assertEquals(404, logo.statusCode(), "The binary response body is not stored: " + logo.body());
    }

    @Test
    @Tag("integration")
    public void testHarUpload_isRecognizedWhateverTheFileIsCalled() throws Exception {
        int id = uploadHar("recording.xml", loadResourceFileAsBytes("testfiles/Sample_Browser.har"), "");

        assertEquals(6, expect(200, get("/v2/scripts/" + id + "/steps")).get("steps").size());
    }

    @Test
    @Tag("integration")
    public void testHarUpload_rejectsAHarWithNothingToImport() throws Exception {
        byte[] har = "{\"log\": {\"entries\": [{\"request\": {\"method\": \"GET\", \"url\": \"data:text/plain,hi\", \"headers\": []}, \"response\": {\"status\": 200, \"headers\": [], \"content\": {}}}]}}"
                .getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = postFiles("/v2/scripts?recording&name=" + URLEncoder.encode(uniqueName("Har"), StandardCharsets.UTF_8),
                "file", Map.of("empty.har", har));

        assertEquals(400, response.statusCode(), "A HAR with no http(s) requests is refused, not stored: " + response.body());
        assertTrue(response.body().contains("no http or https requests"), "The reason is given: " + response.body());
    }

    private String expect200Text(String path) throws Exception {
        HttpResponse<String> response = get(path);
        assertEquals(200, response.statusCode(), response.body());
        return response.body();
    }
}
