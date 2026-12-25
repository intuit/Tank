package com.intuit.tank.mcp;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Cleans a browser HAR before it is imported, so what a load test doesn't need, and the recording user's secrets,
 * never reach Tank: Tank's HAR import keeps every header, cookie, request body and response body it is given.
 * Removes requests to third-party services, static assets and named hosts; removes the recorded request cookies
 * (the agent's cookie jar keeps the cookies the server sets during a replay); and replaces credential values with
 * #{variables}. Never returns a recorded value.
 */
final class HarPreparer {

    /** What to remove and replace */
    record Options(boolean removeThirdParty, boolean removeStatic, List<String> removeHosts, boolean stripCookies,
            boolean redactCredentials, boolean redactAuthorization) {
    }

    /** The cleaned HAR and a report of what changed */
    record Prepared(ObjectNode har, ObjectNode report) {
    }

    /** Keys whose values are credentials; narrower than the analyzer's warning list, since these values change */
    static final Pattern CREDENTIAL_KEY = Pattern.compile(
            "(?i).*(password|passwd|passcode|pwd|secret|api[-_.]?key|private[-_.]?key|access[-_.]?key|cvv|cvc|card[-_.]?number|ssn).*");

    private final JsonMapper mapper;

    HarPreparer(JsonMapper mapper) {
        this.mapper = mapper;
    }

    Prepared prepare(JsonNode har, Options options) {
        if (!har.path("log").path("entries").isArray()) {
            throw new IllegalArgumentException("Not a HAR file: it has no log.entries");
        }
        ObjectNode out = (ObjectNode) har.deepCopy();
        ArrayNode entries = (ArrayNode) out.path("log").path("entries");
        int before = entries.size();
        Map<String, Integer> thirdParty = new TreeMap<>();
        Map<String, Integer> namedHosts = new TreeMap<>();
        int staticRemoved = 0;
        int cookiesStripped = 0;
        int authorization = 0;
        Map<String, String> variables = new LinkedHashMap<>(); // lower-case key -> variable
        Map<String, Set<String>> variableUses = new LinkedHashMap<>();
        Set<String> taken = new HashSet<>();
        List<String> unredacted = new ArrayList<>();

        int index = 0;
        for (Iterator<JsonNode> it = entries.iterator(); it.hasNext();) {
            ObjectNode entry = (ObjectNode) it.next();
            index++;
            JsonNode request = entry.path("request");
            String url = request.path("url").asString("");
            String host = host(url);
            boolean http = url.startsWith("http://") || url.startsWith("https://");
            if (host != null) {
                String named = options.removeHosts().stream()
                        .filter(h -> host.equalsIgnoreCase(h) || host.toLowerCase(Locale.ROOT).endsWith("." + h.toLowerCase(Locale.ROOT)))
                        .findFirst().orElse(null);
                if (named != null) {
                    namedHosts.merge(host, 1, Integer::sum);
                    it.remove();
                    continue;
                }
                if (options.removeThirdParty() && ScriptAnalyzer.isThirdPartyService(host, url)) {
                    thirdParty.merge(host, 1, Integer::sum);
                    it.remove();
                    continue;
                }
            }
            if (options.removeStatic() && http && isStatic(url, entry)) {
                staticRemoved++;
                it.remove();
                continue;
            }
            if (!(request instanceof ObjectNode req)) {
                continue;
            }
            if (options.stripCookies() && stripCookies(req)) {
                cookiesStripped++;
            }
            for (JsonNode header : req.path("headers")) {
                if ("authorization".equalsIgnoreCase(header.path("name").asString(""))) {
                    authorization++;
                    if (options.redactAuthorization()) {
                        ((ObjectNode) header).put("value", "#{" + variable("authorization", variables, taken) + "}");
                        variableUses.computeIfAbsent("authorization", k -> new HashSet<>()).add("requestHeader");
                    }
                }
            }
            if (options.redactCredentials()) {
                redact(req, index, variables, variableUses, taken, unredacted);
            }
        }

        ObjectNode report = mapper.createObjectNode();
        ObjectNode counts = report.putObject("entries");
        counts.put("before", before);
        counts.put("after", entries.size());
        ObjectNode removed = report.putObject("removed");
        if (!thirdParty.isEmpty()) {
            ObjectNode node = removed.putObject("thirdParty");
            node.put("requests", thirdParty.values().stream().mapToInt(Integer::intValue).sum());
            node.set("hosts", mapper.valueToTree(thirdParty));
        }
        if (staticRemoved > 0) {
            removed.put("staticAssets", staticRemoved);
        }
        if (!namedHosts.isEmpty()) {
            removed.set("namedHosts", mapper.valueToTree(namedHosts));
        }
        if (options.stripCookies()) {
            report.put("requestsWithCookiesRemoved", cookiesStripped);
        }
        ArrayNode vars = report.putArray("variables");
        variables.forEach((key, variable) -> {
            ObjectNode v = vars.addObject();
            v.put("name", variable);
            v.put("recordedKey", key);
            v.set("in", mapper.valueToTree(new TreeSet<>(variableUses.getOrDefault(key, Set.of()))));
        });
        if (authorization > 0) {
            ObjectNode auth = report.putObject("authorizationHeaders");
            auth.put("requests", authorization);
            auth.put("replaced", options.redactAuthorization());
            auth.put("note", options.redactAuthorization()
                    ? "Replaced with #{authorization}: set it, or correlate the token from the login response after import"
                    : "Kept as recorded: a token from a login response is correlated after import (tank-filter); a fixed "
                            + "API key should be replaced with a variable (redact_authorization)");
        }
        if (!unredacted.isEmpty()) {
            report.set("credentialsNotReplaced", mapper.valueToTree(unredacted.stream().limit(20).toList()));
        }
        return new Prepared(out, report);
    }

    private static String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isStatic(String url, JsonNode entry) {
        ScriptAnalyzer.Exchange e = new ScriptAnalyzer.Exchange();
        try {
            e.path = URI.create(url).getRawPath();
        } catch (IllegalArgumentException ex) {
            return false;
        }
        e.responseMime = entry.path("response").path("content").path("mimeType").asString(null);
        return ScriptAnalyzer.isStatic(e);
    }

    /** Removes the Cookie header and the cookies list; true when there were any */
    private static boolean stripCookies(ObjectNode request) {
        boolean had = false;
        if (request.path("headers") instanceof ArrayNode headers) {
            for (Iterator<JsonNode> it = headers.iterator(); it.hasNext();) {
                if ("cookie".equalsIgnoreCase(it.next().path("name").asString(""))) {
                    it.remove();
                    had = true;
                }
            }
        }
        if (request.path("cookies") instanceof ArrayNode cookies && !cookies.isEmpty()) {
            cookies.removeAll();
            had = true;
        }
        return had;
    }

    private String variable(String key, Map<String, String> variables, Set<String> taken) {
        return variables.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> {
            String name = ScriptAnalyzer.variableName(key, taken);
            taken.add(name);
            return name;
        });
    }

    private void redact(ObjectNode request, int entry, Map<String, String> variables, Map<String, Set<String>> uses,
            Set<String> taken, List<String> unredacted) {
        // query string: the list and the url
        String url = request.path("url").asString("");
        for (JsonNode q : request.path("queryString")) {
            String key = q.path("name").asString("");
            String value = q.path("value").asString("");
            if (CREDENTIAL_KEY.matcher(key).matches() && !value.isEmpty() && !value.startsWith("#{")) {
                String placeholder = "#{" + variable(key, variables, taken) + "}";
                ((ObjectNode) q).put("value", placeholder);
                // '#' starts a URL's fragment, so the URL carries the placeholder encoded; Tank decodes query values
                url = replacePair(url, key, value, encode(placeholder));
                uses.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add("queryString");
            }
        }
        request.put("url", url);

        // headers other than Authorization, such as X-Api-Key
        for (JsonNode header : request.path("headers")) {
            String key = header.path("name").asString("");
            if (!key.equalsIgnoreCase("authorization") && CREDENTIAL_KEY.matcher(key).matches()
                    && !header.path("value").asString("").startsWith("#{")) {
                ((ObjectNode) header).put("value", "#{" + variable(key, variables, taken) + "}");
                uses.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add("requestHeader");
            }
        }

        if (!(request.path("postData") instanceof ObjectNode postData)) {
            return;
        }
        String mime = postData.path("mimeType").asString("").toLowerCase(Locale.ROOT);
        String text = postData.path("text").asString("");
        boolean changedParams = false;
        for (JsonNode p : postData.path("params")) {
            String key = p.path("name").asString("");
            String value = p.path("value").asString("");
            if (CREDENTIAL_KEY.matcher(key).matches() && !value.isEmpty() && !value.startsWith("#{")) {
                String placeholder = "#{" + variable(key, variables, taken) + "}";
                ((ObjectNode) p).put("value", placeholder);
                text = replacePair(text, key, value, placeholder);
                changedParams = true;
                uses.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add("postData");
            }
        }
        if (changedParams && mime.contains("x-www-form-urlencoded") && postData.path("text").asString("").isEmpty()) {
            // Tank builds the body from the params and URL-encodes them, which would break #{...}: give it the text
            List<String> pairs = new ArrayList<>();
            for (JsonNode p : postData.path("params")) {
                String value = p.path("value").asString("");
                pairs.add(encode(p.path("name").asString("")) + "=" + (value.startsWith("#{") ? value : encode(value)));
            }
            text = String.join("&", pairs);
        }
        if (!changedParams && mime.contains("x-www-form-urlencoded") && !text.isEmpty()) {
            // a form body given only as text
            for (String pair : text.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if (CREDENTIAL_KEY.matcher(key).matches() && !value.isEmpty() && !value.startsWith("#{")) {
                    text = replacePair(text, key, value, "#{" + variable(key, variables, taken) + "}");
                    changedParams = true;
                    uses.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add("postData");
                }
            }
        }
        String trimmed = text.strip();
        if (!changedParams && (mime.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("["))) {
            try {
                JsonNode json = mapper.readTree(trimmed);
                if (redactJson(json, variables, uses, taken)) {
                    text = mapper.writeValueAsString(json);
                }
            } catch (RuntimeException e) {
                if (CREDENTIAL_KEY.matcher(trimmed).find()) {
                    unredacted.add("entry " + entry + ": a request body that looks like JSON but doesn't parse");
                }
            }
        } else if (!changedParams && !trimmed.isEmpty() && !mime.contains("x-www-form-urlencoded")
                && Pattern.compile("(?i)(password|passwd|secret|api.?key)").matcher(trimmed).find()) {
            unredacted.add("entry " + entry + ": a " + (mime.isEmpty() ? "request" : mime) + " body mentions a credential");
        }
        if (!text.equals(postData.path("text").asString(""))) {
            postData.put("text", text);
        }
    }

    private boolean redactJson(JsonNode node, Map<String, String> variables, Map<String, Set<String>> uses, Set<String> taken) {
        boolean changed = false;
        if (node instanceof ObjectNode o) {
            for (String key : new ArrayList<>(o.propertyNames())) {
                JsonNode value = o.get(key);
                if (CREDENTIAL_KEY.matcher(key).matches() && value.isValueNode() && !value.isNull()
                        && !value.asString().isEmpty() && !value.asString().startsWith("#{")) {
                    o.put(key, "#{" + variable(key, variables, taken) + "}");
                    uses.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add("payload");
                    changed = true;
                } else {
                    changed |= redactJson(value, variables, uses, taken);
                }
            }
        } else if (node instanceof ArrayNode a) {
            for (JsonNode item : a) {
                changed |= redactJson(item, variables, uses, taken);
            }
        }
        return changed;
    }

    /** Replaces key=value in a query string or form body, whether the value is raw or URL-encoded */
    static String replacePair(String text, String key, String value, String placeholder) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Map<String, String> forms = new HashMap<>();
        // raw and encoded forms are often the same string, so collect them in a set that allows that
        for (String k : new java.util.LinkedHashSet<>(List.of(key, encode(key)))) {
            for (String v : new java.util.LinkedHashSet<>(List.of(value, encode(value), encode(value).replace("+", "%20")))) {
                forms.put(k + "=" + v, k + "=" + placeholder);
            }
        }
        String out = text;
        for (Map.Entry<String, String> form : forms.entrySet()) {
            out = Pattern.compile("(^|[?&])" + Pattern.quote(form.getKey()) + "(?=&|#|$)")
                    .matcher(out).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + form.getValue()));
        }
        return out;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
