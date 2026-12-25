package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public class ScriptAnalyzerTest {

    private static final String TOKEN = "eyJhbGciOiJIUzI1NiJ9.payload.sig";
    private static final String USER_ID = "u-123456789";
    private static final String CSRF = "Abc123XyZ789qwe";
    private static final String SESSION = "s3ss10nV4lu3xyz";
    private static final String CLIENT_VALUE = "clientValue12345";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ScriptAnalyzer analyzer = new ScriptAnalyzer(mapper);

    /** A HAR of a login flow, with an analytics beacon, a static file and a value the client made up */
    private JsonNode har() {
        ArrayNode entries = mapper.createArrayNode();
        entries.add(entry("GET", "https://app.example.com/login", List.of(), List.of(), null, "text/html",
                "<html><form><input type=\"hidden\" name=\"csrf_token\" value=\"" + CSRF + "\"/></form></html>",
                List.of(), List.of(kv("SESSION", SESSION))));
        entries.add(entry("POST", "https://app.example.com/api/login",
                List.of(kv("sec-ch-ua", "\"Chrome\""), kv("traceparent", "00-abc-def-01")),
                List.of(kv("csrf_token", CSRF), kv("password", "hunter2")), null, "application/json",
                "{\"data\":{\"token\":\"" + TOKEN + "\",\"user\":{\"id\":\"" + USER_ID + "\"},\"items\":[{\"code\":\"ITEM0001x\"}]}}",
                List.of(kv("X-Csrf-Token", "Rotated456Token")), List.of()));
        entries.add(entry("GET", "https://api.example.com/v1/users/" + USER_ID + "/profile",
                List.of(kv("Authorization", "Bearer " + TOKEN), kv("Cookie", "SESSION=" + SESSION),
                        kv("X-Csrf-Token", "Rotated456Token")),
                List.of(), null, "application/json", "{}", List.of(), List.of()));
        entries.add(entry("GET", "https://www.google-analytics.com/collect?tid=UA-1", List.of(), List.of(), null, "image/gif",
                null, List.of(), List.of()));
        entries.add(entry("GET", "https://cdn.example.com/static/app.js", List.of(), List.of(), null,
                "application/javascript", null, List.of(), List.of()));
        entries.add(entry("GET", "https://app.example.com/api/echo?q=" + CLIENT_VALUE, List.of(), List.of(), null,
                "application/json", "{\"echo\":\"" + CLIENT_VALUE + "\"}", List.of(), List.of()));
        entries.add(entry("GET", "https://app.example.com/api/next", List.of(), List.of(kv("x", CLIENT_VALUE)), null,
                "application/json", "{}", List.of(), List.of()));
        ObjectNode har = mapper.createObjectNode();
        har.putObject("log").set("entries", entries);
        return har;
    }

    private ObjectNode kv(String name, String value) {
        ObjectNode o = mapper.createObjectNode();
        o.put("name", name);
        o.put("value", value);
        return o;
    }

    private ObjectNode entry(String method, String url, List<ObjectNode> headers, List<ObjectNode> params, String payload,
            String mime, String body, List<ObjectNode> responseHeaders, List<ObjectNode> responseCookies) {
        ObjectNode entry = mapper.createObjectNode();
        ObjectNode request = entry.putObject("request");
        request.put("method", method);
        request.put("url", url);
        request.set("headers", mapper.valueToTree(headers));
        request.putArray("cookies");
        ArrayNode query = request.putArray("queryString");
        int q = url.indexOf('?');
        if (q > 0) {
            String[] pair = url.substring(q + 1).split("=");
            query.add(kv(pair[0], pair[1]));
        }
        if (!params.isEmpty() || payload != null) {
            ObjectNode postData = request.putObject("postData");
            postData.set("params", mapper.valueToTree(params));
            if (payload != null) {
                postData.put("text", payload);
            }
        }
        ObjectNode response = entry.putObject("response");
        response.put("status", 200);
        response.set("headers", mapper.valueToTree(responseHeaders));
        response.set("cookies", mapper.valueToTree(responseCookies));
        ObjectNode content = response.putObject("content");
        content.put("mimeType", mime);
        if (body != null) {
            content.put("text", body);
        }
        return entry;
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
    public void classifiesHostsStaticAssetsHeadersAndCredentials() {
        JsonNode analysis = analyzer.analyze(analyzer.fromHar(har()), false);

        assertEquals(7, analysis.get("requests").asInt());
        List<String> kinds = new ArrayList<>();
        analysis.get("hosts").forEach(h -> kinds.add(h.get("host").asString() + "=" + h.get("kind").asString()));
        assertTrue(kinds.contains("app.example.com=first-party"), kinds.toString());
        assertTrue(kinds.contains("api.example.com=first-party"), kinds.toString());
        assertTrue(kinds.contains("www.google-analytics.com=third-party service"), kinds.toString());
        assertEquals("app.example.com", analysis.get("hosts").get(0).get("host").asString(), "busiest first");

        assertEquals(2, analysis.get("staticAssets").get("count").asInt(), "the .js file and the gif beacon");
        assertEquals(1, analysis.get("staticAssets").get("matchedByExtension").asInt());

        List<String> headers = new ArrayList<>();
        analysis.get("headersToStrip").forEach(h -> headers.add(h.get("header").asString()));
        assertEquals(List.of("sec-ch-ua", "traceparent"), headers);

        String sensitive = analysis.get("sensitive").toString();
        assertTrue(sensitive.contains("Authorization") && sensitive.contains("password"), sensitive);
        assertFalse(sensitive.contains("hunter2"), "values are never returned");
    }

    @Test
    public void findsValuesTheServerHandedOutAndWhereTheyAreUsed() {
        JsonNode analysis = analyzer.analyze(analyzer.fromHar(har()), false);

        JsonNode token = correlation(analysis, "token");
        assertEquals("/data/token", token.get("source").get("lookup").asString());
        assertEquals(2, token.get("source").get("n").asInt());
        assertEquals("requestHeader", token.get("uses").get(0).get("part").asString());
        assertEquals("Authorization", token.get("uses").get(0).get("key").asString());
        assertEquals("=/data/token", token.get("assignment").get("value").asString());
        assertEquals("bodyAssignment", token.get("assignment").get("type").asString());
        assertFalse(token.get("value").asString().contains("sig"), "long values are only previewed");

        JsonNode id = correlation(analysis, "id");
        assertEquals("/data/user/id", id.get("source").get("lookup").asString());
        assertEquals("path", id.get("uses").get(0).get("part").asString());

        JsonNode csrf = correlation(analysis, "csrf_token");
        assertEquals("html", csrf.get("source").get("location").asString());
        assertEquals("manual", csrf.get("applyWith").asString());
        assertEquals("postData", csrf.get("uses").get(0).get("part").asString());

        JsonNode header = correlation(analysis, "X_Csrf_Token");
        assertEquals("headerAssignment", header.get("assignment").get("type").asString());
        assertEquals("X-Csrf-Token", header.get("assignment").get("value").asString().substring(1));

        String all = analysis.get("correlations").toString();
        assertFalse(all.contains("SESSION"), "the cookie jar sends cookies back by itself");
        assertFalse(all.contains("clientValue"), "the client sent it before any response did");
        assertFalse(all.contains("ITEM0001"), "a value nobody sends back is no correlation");
    }

    @Test
    public void suggestsFiltersInTanksOwnTerms() {
        JsonNode suggestion = analyzer.suggestFilters(analyzer.fromHar(har()), "TurboWidget");
        List<String> purposes = new ArrayList<>();
        suggestion.get("filters").forEach(f -> purposes.add(f.get("purpose").asString()));
        assertTrue(purposes.get(0).startsWith("parameterize host"), purposes.toString());

        JsonNode hostFilter = suggestion.get("filters").get(0).get("filter");
        assertEquals("Hostname", hostFilter.get("conditions").get(0).get("scope").asString());
        assertEquals("Matches", hostFilter.get("conditions").get(0).get("condition").asString());
        assertEquals("app\\.example\\.com", hostFilter.get("conditions").get(0).get("value").asString());
        assertTrue("app.example.com".matches(hostFilter.get("conditions").get(0).get("value").asString()));
        assertEquals("replace", hostFilter.get("actions").get(0).get("action").asString());
        assertEquals("host", hostFilter.get("actions").get(0).get("scope").asString());
        assertEquals("#{host_app}", hostFilter.get("actions").get(0).get("value").asString());
        assertEquals("TurboWidget", hostFilter.get("productName").asString());

        String json = suggestion.toString();
        assertTrue(json.contains("\"name\":\"host_app\",\"recordedValue\":\"app.example.com\""), json);
        assertTrue(json.contains("Remove third-party services"));
        assertTrue(json.contains("www.google-analytics.com"));
        JsonNode staticFilter = find(suggestion, "Remove static assets");
        String regex = staticFilter.get("conditions").get(0).get("value").asString();
        assertTrue("/static/app.js".matches(regex) && !"/api/login".matches(regex));
        JsonNode headers = find(suggestion, "Strip browser and tracing headers");
        assertEquals("Exist", headers.get("conditions").get(0).get("condition").asString());
        assertEquals(2, headers.get("actions").size());
        assertEquals("requestHeader", headers.get("actions").get(0).get("scope").asString());
    }

    private JsonNode find(JsonNode suggestion, String name) {
        for (JsonNode f : suggestion.get("filters")) {
            if (f.get("filter").get("name").asString().equals(name)) {
                return f.get("filter");
            }
        }
        throw new AssertionError("no filter " + name);
    }

    @Test
    public void jsonLookupsMatchTheAgents() {
        JsonNode json = mapper.readTree("{\"status\":\"ok\",\"data\":{\"items\":[{\"id\":\"i1\"},{\"id\":\"i2\"}],\"n\":42}}");
        assertEquals("ok", ScriptAnalyzer.evaluateJsonLookup(json, "/status"));
        assertEquals("ok", ScriptAnalyzer.evaluateJsonLookup(json, "status"));
        assertEquals("i2", ScriptAnalyzer.evaluateJsonLookup(json, "/data/items[2]/id"));
        assertEquals("42", ScriptAnalyzer.evaluateJsonLookup(json, "/data/n"));
        assertNull(ScriptAnalyzer.evaluateJsonLookup(json, "/data/items[3]/id"));
        assertNull(ScriptAnalyzer.evaluateJsonLookup(json, "/data"));
    }

    @Test
    public void dynamicLookingValues() {
        for (String yes : List.of("a1b2c3d4", "550e8400-e29b-41d4-a716-446655440000", TOKEN, "12345678", "AbCdEfGhIjKlMnOpQr")) {
            assertTrue(ScriptAnalyzer.isDynamicLooking(yes), yes);
        }
        for (String no : List.of("short1", "application", "Welcome", "true", "https://x.example.com/a1b2c3d4",
                "two words1", "2026-12-24T10:00:00Z")) {
            assertFalse(ScriptAnalyzer.isDynamicLooking(no), no);
        }
    }

    @Test
    public void domainsAndNames() {
        assertEquals("example.com", ScriptAnalyzer.registrableDomain("a.b.example.com"));
        assertEquals("example.co.uk", ScriptAnalyzer.registrableDomain("www.example.co.uk"));
        assertEquals("10.0.0.1", ScriptAnalyzer.registrableDomain("10.0.0.1"));
        assertEquals("X_Csrf_Token", ScriptAnalyzer.variableName("X-Csrf-Token", Set.of()));
        assertEquals("token_2", ScriptAnalyzer.variableName("token", Set.of("token")));
        assertEquals("v_1st", ScriptAnalyzer.variableName("1st", Set.of()));
    }
}
