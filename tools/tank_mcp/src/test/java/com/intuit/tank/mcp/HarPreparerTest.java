package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intuit.tank.mcp.HarPreparer.Options;
import com.intuit.tank.mcp.HarPreparer.Prepared;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class HarPreparerTest {

    private static final String SECRET = "hunter2&x y";
    private static final Options DEFAULTS = new Options(true, true, List.of(), true, true, false);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final HarPreparer preparer = new HarPreparer(mapper);

    private JsonNode json(String s) {
        return mapper.readTree(s.replace('\'', '"'));
    }

    private static String entry(String method, String url, String headers, String query, String postData, String mime) {
        return "{'request':{'method':'" + method + "','url':'" + url + "','headers':[" + headers + "],'queryString':["
                + query + "],'cookies':[{'name':'SESSION','value':'old'}]" + (postData == null ? "" : ",'postData':" + postData)
                + "},'response':{'status':200,'headers':[],'cookies':[],'content':{'mimeType':'" + mime + "','text':'ok'}}}";
    }

    private JsonNode har(String... entries) {
        return json("{'log':{'version':'1.2','entries':[" + String.join(",", entries) + "]}}");
    }

    private List<String> urls(JsonNode har) {
        List<String> urls = new ArrayList<>();
        har.path("log").path("entries").forEach(e -> urls.add(e.path("request").path("url").asString()));
        return urls;
    }

    @Test
    public void removesThirdPartyStaticAndNamedHosts() {
        JsonNode har = har(
                entry("GET", "https://app.example.com/", "", "", null, "text/html"),
                entry("GET", "https://www.google-analytics.com/collect?v=1", "", "", null, "image/gif"),
                entry("GET", "https://app.example.com/static/main.js", "", "", null, "application/javascript"),
                entry("GET", "https://app.example.com/logo", "", "", null, "image/png"),
                entry("GET", "https://chat.vendor.io/widget", "", "", null, "application/json"),
                entry("GET", "https://eu.chat.vendor.io/poll", "", "", null, "application/json"),
                entry("GET", "https://app.example.com/api/items", "", "", null, "application/json"));
        Prepared p = preparer.prepare(har, new Options(true, true, List.of("chat.vendor.io"), true, true, false));

        assertEquals(List.of("https://app.example.com/", "https://app.example.com/api/items"), urls(p.har()));
        JsonNode r = p.report();
        assertEquals(7, r.get("entries").get("before").asInt());
        assertEquals(2, r.get("entries").get("after").asInt());
        assertEquals(1, r.get("removed").get("thirdParty").get("hosts").get("www.google-analytics.com").asInt());
        assertEquals(2, r.get("removed").get("staticAssets").asInt(), "by extension and by mime type");
        assertEquals(2, r.get("removed").get("namedHosts").size(), "the host and its subdomain");
        assertEquals(7, har.path("log").path("entries").size(), "the input is not changed");
    }

    @Test
    public void keepsEverythingWhenToldTo() {
        JsonNode har = har(entry("GET", "https://www.google-analytics.com/c", "{'name':'Cookie','value':'a=b'}", "", null, "image/gif"));
        Prepared p = preparer.prepare(har, new Options(false, false, List.of(), false, false, false));
        assertEquals(har, p.har());
    }

    @Test
    public void stripsRecordedCookies() {
        JsonNode har = har(entry("GET", "https://app.example.com/a", "{'name':'Cookie','value':'SESSION=old'},{'name':'Accept','value':'*/*'}",
                "", null, "text/html"));
        Prepared p = preparer.prepare(har, DEFAULTS);
        JsonNode request = p.har().path("log").path("entries").get(0).path("request");
        assertEquals(1, request.get("headers").size());
        assertEquals("Accept", request.get("headers").get(0).get("name").asString());
        assertTrue(request.get("cookies").isEmpty());
        assertEquals(1, p.report().get("requestsWithCookiesRemoved").asInt());
    }

    @Test
    public void replacesCredentialsEverywhereWithOneVariablePerKey() {
        String encoded = "hunter2%26x+y";
        JsonNode har = har(
                // a form with both params and text
                entry("POST", "https://app.example.com/login", "", "",
                        "{'mimeType':'application/x-www-form-urlencoded','params':[{'name':'user','value':'kim'},"
                                + "{'name':'password','value':'" + SECRET + "'}],'text':'user=kim&password=" + encoded + "'}",
                        "text/html"),
                // a form with params only: Tank would build and encode the body itself
                entry("POST", "https://app.example.com/login2", "", "",
                        "{'mimeType':'application/x-www-form-urlencoded','params':[{'name':'password','value':'" + SECRET + "'}]}",
                        "text/html"),
                // a form given only as text
                entry("POST", "https://app.example.com/login3", "", "",
                        "{'mimeType':'application/x-www-form-urlencoded','text':'Password=" + encoded + "&keep=1'}", "text/html"),
                // JSON, nested, plus a header and a query string
                entry("POST", "https://app.example.com/api/session?api_key=k3y&page=2",
                        "{'name':'X-Api-Key','value':'k3y'},{'name':'Authorization','value':'Bearer abc'}",
                        "{'name':'api_key','value':'k3y'},{'name':'page','value':'2'}",
                        "{'mimeType':'application/json','text':'{\\'auth\\':{\\'password\\':\\'" + SECRET + "\\',\\'remember\\':true}}'}",
                        "application/json"));
        Prepared p = preparer.prepare(har, DEFAULTS);
        JsonNode entries = p.har().path("log").path("entries");

        JsonNode form = entries.get(0).path("request").path("postData");
        assertEquals("user=kim&password=#{password}", form.get("text").asString());
        assertEquals("#{password}", form.get("params").get(1).get("value").asString());
        assertEquals("kim", form.get("params").get(0).get("value").asString());

        assertEquals("password=#{password}", entries.get(1).path("request").path("postData").get("text").asString(),
                "a body Tank won't re-encode");
        assertEquals("Password=#{password}&keep=1", entries.get(2).path("request").path("postData").get("text").asString(),
                "keys differing only in case share a variable");

        JsonNode api = entries.get(3).path("request");
        assertEquals("https://app.example.com/api/session?api_key=%23%7Bapi_key%7D&page=2", api.get("url").asString(),
                "encoded, or the URL would end at the #");
        assertEquals("#{api_key}", api.get("queryString").get(0).get("value").asString());
        assertEquals("#{X_Api_Key}", api.get("headers").get(0).get("value").asString());
        assertEquals("Bearer abc", api.get("headers").get(1).get("value").asString(), "kept by default");
        JsonNode body = mapper.readTree(api.path("postData").get("text").asString());
        assertEquals("#{password}", body.get("auth").get("password").asString());
        assertTrue(body.get("auth").get("remember").asBoolean());

        JsonNode r = p.report();
        List<String> names = new ArrayList<>();
        r.get("variables").forEach(v -> names.add(v.get("name").asString()));
        assertEquals(List.of("password", "api_key", "X_Api_Key"), names);
        assertFalse(r.get("authorizationHeaders").get("replaced").asBoolean());
        String report = r.toString();
        assertFalse(report.contains("hunter2") || report.contains("k3y") || report.contains("abc") || report.contains("kim"),
                "the report never carries a recorded value: " + report);
        assertFalse(p.har().toString().contains("hunter2"));
    }

    @Test
    public void replacesAuthorizationOnlyWhenAsked() {
        JsonNode har = har(entry("GET", "https://app.example.com/a", "{'name':'Authorization','value':'Bearer abc'}", "", null, "text/html"));
        Prepared p = preparer.prepare(har, new Options(true, true, List.of(), true, true, true));
        assertEquals("#{authorization}", p.har().path("log").path("entries").get(0).path("request").path("headers").get(0)
                .get("value").asString());
        assertTrue(p.report().get("authorizationHeaders").get("replaced").asBoolean());
    }

    @Test
    public void reportsCredentialsItCannotReplace() {
        JsonNode har = har(entry("POST", "https://app.example.com/a", "", "",
                "{'mimeType':'text/xml','text':'<login><password>x</password></login>'}", "text/xml"));
        Prepared p = preparer.prepare(har, DEFAULTS);
        assertTrue(p.report().get("credentialsNotReplaced").get(0).asString().startsWith("entry 1: a text/xml body"));
    }

    @Test
    public void theResultStillAnalyzes() {
        JsonNode har = har(entry("POST", "https://app.example.com/login", "", "",
                "{'mimeType':'application/json','text':'{\\'password\\':\\'x\\'}'}", "application/json"));
        Prepared p = preparer.prepare(har, DEFAULTS);
        assertEquals(1, new ScriptAnalyzer(mapper).fromHar(p.har()).size());
    }

    @Test
    public void refusesSomethingThatIsNotAHar() {
        assertThrows(IllegalArgumentException.class, () -> preparer.prepare(json("{'entries':[]}"), DEFAULTS));
    }

    @Test
    public void pairsAreReplacedWholeOnly() {
        assertEquals("a=1&pwd=#{p}&pwd2=x", HarPreparer.replacePair("a=1&pwd=x&pwd2=x", "pwd", "x", "#{p}"));
        assertEquals("?pwd=#{p}", HarPreparer.replacePair("?pwd=a%20b", "pwd", "a b", "#{p}"));
        assertEquals("xpwd=x", HarPreparer.replacePair("xpwd=x", "pwd", "x", "#{p}"));
    }
}
