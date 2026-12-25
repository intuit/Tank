/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Finds what a recording needs before it can be replayed under load: hosts to parameterize, third-party and static
 * requests to remove, headers to strip, and values a response handed out that later requests send back (correlation).
 * Works on a saved script's steps (with their recorded responses) or on a HAR file, so it can run before an import.
 */
public final class ScriptAnalyzer {

    /** A key and value from a request or response */
    record KV(String key, String value) {
    }

    /** One request and its recorded response, numbered as get_script_steps numbers steps */
    static final class Exchange {
        int n;
        String uuid;
        String method;
        String url;
        String host;
        String protocol;
        String path;
        List<KV> query = new ArrayList<>();
        List<KV> headers = new ArrayList<>();
        List<KV> cookies = new ArrayList<>();
        List<KV> postData = new ArrayList<>();
        String payload;
        int status;
        List<KV> responseHeaders = new ArrayList<>();
        List<KV> responseCookies = new ArrayList<>();
        String responseBody;
        String responseMime;
        Set<String> assignedLookups = new HashSet<>();
        Set<String> assignedVariables = new HashSet<>();
        boolean hasValidation;
    }

    /** Where a dynamic value came from */
    record Origin(Exchange exchange, String location, String lookup, String name, String value) {
    }

    private static final Pattern STATIC_PATH = Pattern.compile(
            "(?i).*\\.(js|mjs|css|png|jpe?g|gif|svg|webp|avif|ico|bmp|woff2?|ttf|otf|eot|map|mp4|webm|mp3|wav)$");
    static final String STATIC_PATH_REGEX = "(?i).*\\.(js|mjs|css|png|jpe?g|gif|svg|webp|avif|ico|bmp|woff2?|ttf|otf|eot|map|mp4|webm|mp3|wav)";

    /** Host fragments of analytics, advertising, monitoring and tag services */
    private static final List<String> THIRD_PARTY = List.of("google-analytics", "googletagmanager", "doubleclick",
            "googlesyndication", "googleadservices", "facebook.net", "facebook.com/tr", "connect.facebook", "hotjar",
            "newrelic", "nr-data", "segment.io", "segment.com", "optimizely", "omtrdc", "demdex", "adobedtm",
            "everesttech", "fullstory", "datadoghq", "browser-intake", "sentry.io", "quantserve", "scorecardresearch",
            "bing.com", "clarity.ms", "linkedin.com/px", "ads.linkedin", "pinterest", "tiktok", "twitter.com/i/adsct",
            "branch.io", "amplitude", "mixpanel", "launchdarkly", "split.io", "onetrust", "cookielaw", "trustarc",
            "fonts.googleapis", "fonts.gstatic", "gstatic.com", "recaptcha", "dynatrace", "akamaihd", "go-mpulse",
            "bluekai", "krxd", "rlcdn", "adsrvr", "criteo", "taboola", "outbrain", "yahoo.com/ads", "qualtrics");

    /** Request headers that only describe the browser, trace one request, or are not replayed */
    private static final Map<String, String> HEADER_REASONS = new LinkedHashMap<>();

    static {
        HEADER_REASONS.put("sec-ch-ua", "browser client hint");
        HEADER_REASONS.put("sec-fetch-", "browser fetch metadata");
        HEADER_REASONS.put("sec-gpc", "browser privacy signal");
        HEADER_REASONS.put("upgrade-insecure-requests", "browser navigation hint");
        HEADER_REASONS.put("priority", "browser priority hint");
        HEADER_REASONS.put("dnt", "browser privacy signal");
        HEADER_REASONS.put("traceparent", "trace id of the recorded request");
        HEADER_REASONS.put("tracestate", "trace id of the recorded request");
        HEADER_REASONS.put("x-b3-", "trace id of the recorded request");
        HEADER_REASONS.put("b3", "trace id of the recorded request");
        HEADER_REASONS.put("x-request-id", "id of the recorded request");
        HEADER_REASONS.put("x-correlation-id", "id of the recorded request");
        HEADER_REASONS.put("x-amzn-trace-id", "trace id of the recorded request");
        HEADER_REASONS.put("newrelic", "monitoring header");
        HEADER_REASONS.put("x-newrelic-id", "monitoring header");
        HEADER_REASONS.put("x-datadog-", "monitoring header");
        HEADER_REASONS.put("x-dynatrace", "monitoring header");
        HEADER_REASONS.put("x-client-data", "browser experiment state");
    }

    private static final Set<String> BORING_RESPONSE_HEADERS = Set.of("date", "content-type", "content-length", "server",
            "cache-control", "expires", "pragma", "vary", "connection", "keep-alive", "set-cookie", "etag",
            "last-modified", "accept-ranges", "age", "via", "strict-transport-security", "content-encoding",
            "transfer-encoding", "content-security-policy", "x-content-type-options", "x-frame-options",
            "x-xss-protection", "referrer-policy", "access-control-allow-origin", "access-control-allow-credentials",
            "access-control-allow-headers", "access-control-allow-methods", "access-control-expose-headers",
            "permissions-policy", "alt-svc", "report-to", "nel", "server-timing", "timing-allow-origin", "x-cache",
            "cf-ray", "cf-cache-status", "content-disposition", "location");

    private static final Pattern HIDDEN_INPUT = Pattern.compile("<input\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");
    private static final Pattern META = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOOKUP_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final Pattern SENSITIVE_KEY = Pattern.compile("(?i).*(pass(word|wd)?|pwd|secret|ssn|card.?number|cvv|api.?key|private.?key).*");

    private static final int MAX_CANDIDATES = 30;
    private static final int MAX_USES_SHOWN = 10;

    private final JsonMapper mapper;

    ScriptAnalyzer(JsonMapper mapper) {
        this.mapper = mapper;
    }

    // ---------------------------------------------------------------- reading sources

    /**
     * @param responses
     *            reads a step's recorded response body by uuid, or null when there is none
     * @param maxResponses
     *            how many bodies to read at most
     */
    List<Exchange> fromScript(JsonNode steps, Function<String, String> responses, int maxResponses, int[] responsesRead) {
        List<Exchange> out = new ArrayList<>();
        int n = 0;
        for (JsonNode step : steps) {
            n++;
            if (!"request".equalsIgnoreCase(Steps.text(step, "type"))) {
                continue;
            }
            Exchange e = new Exchange();
            e.n = n;
            e.uuid = Steps.text(step, "uuid");
            e.method = Steps.text(step, "method");
            e.url = Steps.text(step, "url");
            e.host = Steps.text(step, "hostname");
            e.protocol = Steps.text(step, "protocol");
            e.path = Steps.text(step, "simplePath");
            e.payload = Steps.text(step, "payload");
            e.query = kvs(step.get("queryStrings"));
            e.headers = kvs(step.get("requestheaders"));
            e.cookies = kvs(step.get("requestCookies"));
            e.postData = kvs(step.get("postDatas"));
            e.responseHeaders = kvs(step.get("responseheaders"));
            e.responseCookies = kvs(step.get("responseCookies"));
            e.responseMime = Steps.text(step, "mimetype");
            String format = Steps.text(step, "respFormat");
            if (e.responseMime == null && format != null) {
                e.responseMime = format;
            }
            for (JsonNode data : step.path("responseData")) {
                String type = String.valueOf(Steps.text(data, "type"));
                String value = String.valueOf(Steps.text(data, "value"));
                if (type.endsWith("Assignment") || (value.startsWith("=") && !value.startsWith("=="))) {
                    e.assignedVariables.add(String.valueOf(Steps.text(data, "key")));
                    e.assignedLookups.add(value.replaceFirst("^=+", ""));
                } else {
                    e.hasValidation = true;
                }
            }
            if (e.uuid != null && responsesRead[0] < maxResponses && mayHaveTextBody(e)) {
                responsesRead[0]++;
                e.responseBody = responses.apply(e.uuid);
            }
            out.add(e);
        }
        return out;
    }

    private static boolean mayHaveTextBody(Exchange e) {
        if (e.path != null && STATIC_PATH.matcher(e.path).matches()) {
            return false;
        }
        String mime = e.responseMime == null ? "" : e.responseMime.toLowerCase(Locale.ROOT);
        return !(mime.startsWith("image") || mime.startsWith("font") || mime.contains("css") || mime.contains("javascript")
                || mime.startsWith("video") || mime.startsWith("audio"));
    }

    List<Exchange> fromHar(JsonNode har) {
        List<Exchange> out = new ArrayList<>();
        int n = 0;
        for (JsonNode entry : har.path("log").path("entries")) {
            JsonNode request = entry.path("request");
            String url = Steps.text(request, "url");
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                continue;
            }
            n++;
            Exchange e = new Exchange();
            e.n = n;
            e.method = Steps.text(request, "method");
            e.url = url;
            try {
                URI uri = URI.create(url);
                e.host = uri.getHost();
                e.protocol = uri.getScheme();
                e.path = uri.getRawPath();
            } catch (IllegalArgumentException ex) {
                e.host = url;
            }
            e.query = nameValues(request.get("queryString"));
            e.headers = nameValues(request.get("headers"));
            e.cookies = nameValues(request.get("cookies"));
            JsonNode postData = request.path("postData");
            e.postData = nameValues(postData.get("params"));
            e.payload = Steps.text(postData, "text");
            JsonNode response = entry.path("response");
            e.status = response.path("status").asInt();
            e.responseHeaders = nameValues(response.get("headers"));
            e.responseCookies = nameValues(response.get("cookies"));
            JsonNode content = response.path("content");
            e.responseMime = Steps.text(content, "mimeType");
            if (!"base64".equals(Steps.text(content, "encoding"))) {
                e.responseBody = Steps.text(content, "text");
            }
            out.add(e);
        }
        return out;
    }

    private static List<KV> kvs(JsonNode array) {
        List<KV> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                out.add(new KV(String.valueOf(Steps.text(item, "key")), Steps.text(item, "value")));
            }
        }
        return out;
    }

    private static List<KV> nameValues(JsonNode array) {
        List<KV> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                out.add(new KV(String.valueOf(Steps.text(item, "name")), Steps.text(item, "value")));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- analysis

    ObjectNode analyze(List<Exchange> exchanges, boolean fromScript) {
        ObjectNode out = mapper.createObjectNode();
        out.put("requests", exchanges.size());
        out.set("hosts", hosts(exchanges));
        out.set("staticAssets", staticAssets(exchanges));
        out.set("headersToStrip", headers(exchanges));
        out.set("correlations", correlations(exchanges, fromScript));
        if (fromScript) {
            out.put("requestsWithoutValidation", exchanges.stream().filter(e -> !e.hasValidation).count());
        }
        out.set("sensitive", sensitive(exchanges));
        return out;
    }

    /** The domain most requests go to: the last two labels of the busiest host, or three for a.co.uk-style names */
    static String primaryDomain(List<Exchange> exchanges) {
        Map<String, Integer> counts = new HashMap<>();
        for (Exchange e : exchanges) {
            if (e.host != null && !e.host.contains("#{")) {
                counts.merge(e.host, 1, Integer::sum);
            }
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue())
                .map(entry -> registrableDomain(entry.getKey())).orElse(null);
    }

    static String registrableDomain(String host) {
        if (host.matches("[0-9.]+") || !host.contains(".")) {
            return host;
        }
        String[] labels = host.split("\\.");
        int keep = labels.length >= 3 && labels[labels.length - 1].length() == 2 && labels[labels.length - 2].length() <= 3 ? 3 : 2;
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, labels.length - keep); i < labels.length; i++) {
            sb.append(sb.length() == 0 ? "" : ".").append(labels[i]);
        }
        return sb.toString();
    }

    static boolean isThirdPartyService(String host, String url) {
        String h = (host == null ? "" : host.toLowerCase(Locale.ROOT)) + " " + (url == null ? "" : url.toLowerCase(Locale.ROOT));
        return THIRD_PARTY.stream().anyMatch(h::contains);
    }

    private ArrayNode hosts(List<Exchange> exchanges) {
        String primary = primaryDomain(exchanges);
        Map<String, ObjectNode> byHost = new LinkedHashMap<>();
        for (Exchange e : exchanges) {
            String host = String.valueOf(e.host);
            ObjectNode node = byHost.computeIfAbsent(host, h -> {
                ObjectNode o = mapper.createObjectNode();
                o.put("host", h);
                o.put("protocol", e.protocol);
                o.put("requests", 0);
                o.put("firstStep", e.n);
                if (h.contains("#{")) {
                    o.put("kind", "parameterized");
                } else if (isThirdPartyService(h, e.url)) {
                    o.put("kind", "third-party service");
                } else if (primary != null && (h.equals(primary) || h.endsWith("." + primary))) {
                    o.put("kind", "first-party");
                } else {
                    o.put("kind", "other");
                }
                return o;
            });
            node.put("requests", node.get("requests").asInt() + 1);
        }
        ArrayNode out = mapper.createArrayNode();
        byHost.values().stream().sorted(Comparator.comparingInt((ObjectNode o) -> -o.get("requests").asInt())).forEach(out::add);
        return out;
    }

    static boolean isStatic(Exchange e) {
        if (e.path != null && STATIC_PATH.matcher(e.path).matches()) {
            return true;
        }
        String mime = e.responseMime == null ? "" : e.responseMime.toLowerCase(Locale.ROOT);
        return mime.startsWith("image/") || mime.startsWith("font/") || mime.equals("text/css")
                || mime.contains("javascript") || mime.startsWith("video/") || mime.startsWith("audio/");
    }

    private ObjectNode staticAssets(List<Exchange> exchanges) {
        ObjectNode out = mapper.createObjectNode();
        ArrayNode samples = mapper.createArrayNode();
        int count = 0;
        int byPathOnly = 0;
        for (Exchange e : exchanges) {
            if (isStatic(e)) {
                count++;
                if (e.path != null && STATIC_PATH.matcher(e.path).matches()) {
                    byPathOnly++;
                }
                if (samples.size() < 5) {
                    samples.add(e.n + " " + e.host + e.path);
                }
            }
        }
        out.put("count", count);
        out.put("matchedByExtension", byPathOnly);
        out.set("samples", samples);
        return out;
    }

    private ArrayNode headers(List<Exchange> exchanges) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> reasons = new HashMap<>();
        for (Exchange e : exchanges) {
            for (KV header : e.headers) {
                String key = header.key().toLowerCase(Locale.ROOT);
                for (Map.Entry<String, String> reason : HEADER_REASONS.entrySet()) {
                    String prefix = reason.getKey();
                    if (prefix.endsWith("-") ? key.startsWith(prefix) : key.equals(prefix) || key.startsWith(prefix + "-")) {
                        counts.merge(header.key(), 1, Integer::sum);
                        reasons.put(header.key(), reason.getValue());
                        break;
                    }
                }
            }
        }
        ArrayNode out = mapper.createArrayNode();
        counts.forEach((key, count) -> {
            ObjectNode o = out.addObject();
            o.put("header", key);
            o.put("requests", count);
            o.put("reason", reasons.get(key));
        });
        return out;
    }

    /** Request parts that look like credentials or personal data, by key only: values are never returned */
    private ArrayNode sensitive(List<Exchange> exchanges) {
        ArrayNode out = mapper.createArrayNode();
        for (Exchange e : exchanges) {
            for (KV header : e.headers) {
                if (header.key().equalsIgnoreCase("authorization") || header.key().equalsIgnoreCase("proxy-authorization")) {
                    add(out, e, "requestHeader", header.key());
                }
            }
            for (KV data : e.postData) {
                if (SENSITIVE_KEY.matcher(data.key()).matches()) {
                    add(out, e, "postData", data.key());
                }
            }
            for (KV q : e.query) {
                if (SENSITIVE_KEY.matcher(q.key()).matches()) {
                    add(out, e, "queryString", q.key());
                }
            }
            if (e.payload != null) {
                Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:").matcher(e.payload);
                while (m.find()) {
                    if (SENSITIVE_KEY.matcher(m.group(1)).matches()) {
                        add(out, e, "payload", m.group(1));
                    }
                }
            }
            if (out.size() >= 50) {
                break;
            }
        }
        return out;
    }

    private static void add(ArrayNode out, Exchange e, String part, String key) {
        ObjectNode o = out.addObject();
        o.put("n", e.n);
        o.put("part", part);
        o.put("key", key);
    }

    // ---------------------------------------------------------------- correlation

    static boolean isDynamicLooking(String value) {
        if (value == null || value.length() < 8 || value.length() > 4096 || value.contains("://") || value.matches(".*\\s.*")) {
            return false;
        }
        if (value.matches("(?i)true|false|null|undefined")) {
            return false;
        }
        boolean digit = value.chars().anyMatch(Character::isDigit);
        boolean upper = value.chars().anyMatch(Character::isUpperCase);
        boolean lower = value.chars().anyMatch(Character::isLowerCase);
        boolean symbol = value.chars().anyMatch(c -> c == '-' || c == '_' || c == '.' || c == '=' || c == '+' || c == '/');
        if (value.matches("\\d+")) {
            return value.length() >= 8; // ids
        }
        if (value.matches("[a-z]+") || value.matches("[A-Z][a-z]+")) {
            return false; // words
        }
        if (value.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
            return false; // dates and timestamps change, but the client rarely sends them back as a token
        }
        return (digit && (upper || lower)) || (upper && lower && value.length() >= 16) || (symbol && digit);
    }

    /** Values a response handed out, earliest response first */
    List<Origin> origins(Exchange e) {
        List<Origin> out = new ArrayList<>();
        String body = e.responseBody;
        String mime = e.responseMime == null ? "" : e.responseMime.toLowerCase(Locale.ROOT);
        if (body != null && !body.isBlank()) {
            String trimmed = body.strip();
            if (mime.contains("json") || trimmed.startsWith("{")) {
                try {
                    JsonNode json = mapper.readTree(trimmed);
                    if (json.isObject()) {
                        walk(json, "", null, e, out);
                    }
                } catch (RuntimeException ignored) {
                    // not JSON after all
                }
            } else if (mime.contains("html") || trimmed.startsWith("<")) {
                html(trimmed, e, out);
            }
        }
        for (KV header : e.responseHeaders) {
            String key = header.key().toLowerCase(Locale.ROOT);
            if (!BORING_RESPONSE_HEADERS.contains(key) && isDynamicLooking(header.value())) {
                out.add(new Origin(e, "header", header.key(), header.key(), header.value()));
            }
            if (key.equals("location") && header.value() != null) {
                // a redirect often carries a code or state in its query string
                int q = header.value().indexOf('?');
                if (q >= 0) {
                    for (String pair : header.value().substring(q + 1).split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq > 0) {
                            String value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                            if (isDynamicLooking(value)) {
                                out.add(new Origin(e, "location", null, pair.substring(0, eq), value));
                            }
                        }
                    }
                }
            }
        }
        for (KV cookie : e.responseCookies) {
            if (isDynamicLooking(cookie.value())) {
                out.add(new Origin(e, "cookie", cookie.key(), cookie.key(), cookie.value()));
            }
        }
        return out;
    }

    private void walk(JsonNode node, String path, String name, Exchange e, List<Origin> out) {
        if (out.size() > 500) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                if (!LOOKUP_NAME.matcher(field.getKey()).matches()) {
                    continue; // the agent's lookup can't name this key
                }
                walk(field.getValue(), path + "/" + field.getKey(), field.getKey(), e, out);
            }
        } else if (node.isArray()) {
            int i = 0;
            for (JsonNode item : node) {
                i++;
                if (i > 20) {
                    break;
                }
                // the agent's lookups count array items from 1
                walk(item, path + "[" + i + "]", name, e, out);
            }
        } else if (node.isString() || node.isIntegralNumber()) {
            String value = node.asString();
            if (isDynamicLooking(value)) {
                out.add(new Origin(e, "body", path, name, value));
            }
        }
    }

    private void html(String body, Exchange e, List<Origin> out) {
        Matcher input = HIDDEN_INPUT.matcher(body);
        while (input.find()) {
            Map<String, String> attributes = attributes(input.group());
            if ("hidden".equalsIgnoreCase(attributes.get("type")) && attributes.get("name") != null
                    && isDynamicLooking(attributes.get("value"))) {
                out.add(new Origin(e, "html", null, attributes.get("name"), attributes.get("value")));
            }
        }
        Matcher meta = META.matcher(body);
        while (meta.find()) {
            Map<String, String> attributes = attributes(meta.group());
            String name = attributes.getOrDefault("name", "");
            if (name.toLowerCase(Locale.ROOT).contains("csrf") && isDynamicLooking(attributes.get("content"))) {
                out.add(new Origin(e, "html", null, name, attributes.get("content")));
            }
        }
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> map = new HashMap<>();
        Matcher m = ATTRIBUTE.matcher(tag);
        while (m.find()) {
            map.put(m.group(1).toLowerCase(Locale.ROOT), m.group(3) != null ? m.group(3) : m.group(4));
        }
        return map;
    }

    /** Where a request sends a value: [part, key] pairs */
    static List<String[]> usesIn(Exchange e, String value, boolean includeCookies) {
        List<String[]> uses = new ArrayList<>();
        String encoded = URLEncoder.encode(value, StandardCharsets.UTF_8);
        java.util.function.Predicate<String> has = s -> s != null && (s.contains(value) || (!encoded.equals(value) && s.contains(encoded)));
        if (has.test(e.path)) {
            uses.add(new String[] { "path", null });
        }
        e.query.stream().filter(kv -> has.test(kv.value())).forEach(kv -> uses.add(new String[] { "queryString", kv.key() }));
        e.postData.stream().filter(kv -> has.test(kv.value())).forEach(kv -> uses.add(new String[] { "postData", kv.key() }));
        e.headers.stream().filter(kv -> !kv.key().equalsIgnoreCase("cookie") && has.test(kv.value()))
                .forEach(kv -> uses.add(new String[] { "requestHeader", kv.key() }));
        if (includeCookies) {
            e.cookies.stream().filter(kv -> has.test(kv.value())).forEach(kv -> uses.add(new String[] { "requestCookie", kv.key() }));
        }
        if (e.postData.isEmpty() && has.test(e.payload)) {
            uses.add(new String[] { "payload", null });
        }
        return uses;
    }

    private ArrayNode correlations(List<Exchange> exchanges, boolean fromScript) {
        Map<String, Origin> firstOrigin = new LinkedHashMap<>();
        Set<String> sentBefore = new HashSet<>();
        Map<String, Integer> originIndex = new HashMap<>();
        for (int i = 0; i < exchanges.size(); i++) {
            Exchange e = exchanges.get(i);
            // what this request sent was the client's before the response came: a response echoing it is no origin
            sentValues(e).forEach(sentBefore::add);
            for (Origin origin : origins(e)) {
                if (!firstOrigin.containsKey(origin.value()) && !sentBefore.contains(origin.value())) {
                    firstOrigin.put(origin.value(), origin);
                    originIndex.put(origin.value(), i);
                }
            }
        }

        List<ObjectNode> candidates = new ArrayList<>();
        Set<String> names = new HashSet<>();
        exchanges.forEach(e -> names.addAll(e.assignedVariables));
        for (Map.Entry<String, Origin> entry : firstOrigin.entrySet()) {
            Origin origin = entry.getValue();
            int from = originIndex.get(entry.getKey());
            List<ObjectNode> uses = new ArrayList<>();
            for (int j = from + 1; j < exchanges.size(); j++) {
                Exchange later = exchanges.get(j);
                // the agent's cookie jar sends cookies back by itself
                for (String[] use : usesIn(later, origin.value(), !"cookie".equals(origin.location()))) {
                    ObjectNode u = mapper.createObjectNode();
                    u.put("n", later.n);
                    if (later.uuid != null) {
                        u.put("uuid", later.uuid);
                    }
                    u.put("part", use[0]);
                    if (use[1] != null) {
                        u.put("key", use[1]);
                    }
                    uses.add(u);
                }
            }
            if (uses.isEmpty()) {
                continue;
            }
            ObjectNode c = mapper.createObjectNode();
            String variable = variableName(origin.name(), names);
            names.add(variable);
            c.put("variable", variable);
            c.put("value", preview(origin.value()));
            ObjectNode source = c.putObject("source");
            source.put("n", origin.exchange().n);
            if (origin.exchange().uuid != null) {
                source.put("uuid", origin.exchange().uuid);
            }
            source.put("location", origin.location());
            if (origin.lookup() != null) {
                source.put("lookup", origin.lookup());
            }
            source.put("name", origin.name());
            boolean alreadyAssigned = origin.lookup() != null && origin.exchange().assignedLookups.contains(origin.lookup());
            c.put("alreadyAssigned", alreadyAssigned);
            c.put("useCount", uses.size());
            ArrayNode usesNode = c.putArray("uses");
            uses.stream().limit(MAX_USES_SHOWN).forEach(usesNode::add);
            if (origin.lookup() != null) {
                ObjectNode assignment = c.putObject("assignment");
                assignment.put("key", variable);
                assignment.put("value", "=" + origin.lookup());
                assignment.put("type", switch (origin.location()) {
                    case "header" -> "headerAssignment";
                    case "cookie" -> "cookieAssignment";
                    default -> "bodyAssignment";
                });
                assignment.put("phase", "POST_REQUEST");
                c.put("applyWith", fromScript ? "apply_correlation" : "import the HAR, analyze the script, then apply_correlation");
            } else {
                c.put("applyWith", "manual");
                c.put("note", "location".equals(origin.location())
                        ? "The value is inside a redirect's Location header; extract it with a header assignment of Location and a string function, or a Logic step"
                        : "The value is in an HTML page; the agent has no lookup for HTML bodies. Set the step's response format to XML if the page is well-formed XHTML and use an XPath, or use a Logic step");
            }
            candidates.add(c);
        }
        candidates.sort(Comparator.comparingInt((ObjectNode c) -> c.get("alreadyAssigned").asBoolean() ? 1 : 0)
                .thenComparingInt(c -> -c.get("useCount").asInt()));
        ArrayNode out = mapper.createArrayNode();
        candidates.stream().limit(MAX_CANDIDATES).forEach(out::add);
        return out;
    }

    private static List<String> sentValues(Exchange e) {
        List<String> values = new ArrayList<>();
        e.query.forEach(kv -> values.add(kv.value()));
        e.postData.forEach(kv -> values.add(kv.value()));
        e.headers.forEach(kv -> values.add(kv.value()));
        if (e.path != null) {
            for (String segment : e.path.split("/")) {
                values.add(segment);
            }
        }
        values.removeIf(v -> v == null || v.length() < 8);
        return values;
    }

    static String variableName(String hint, Set<String> taken) {
        String base = hint == null ? "value" : hint.replaceAll("[^A-Za-z0-9_]", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "v_" + base;
        }
        String name = base;
        int i = 2;
        while (taken.contains(name)) {
            name = base + "_" + i++;
        }
        return name;
    }

    static String preview(String value) {
        return value.length() <= 16 ? value : value.substring(0, 12) + "…(" + value.length() + " chars)";
    }

    // ---------------------------------------------------------------- lookups and filters

    /** Reads a lookup the way the agent does for a JSON body: /a/b[1]/c, arrays counted from 1 */
    static String evaluateJsonLookup(JsonNode root, String lookup) {
        JsonNode node = root;
        for (String segment : lookup.replaceFirst("^/", "").split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            Matcher m = Pattern.compile("([^\\[]+)((\\[\\d+\\])*)").matcher(segment);
            if (!m.matches()) {
                return null;
            }
            node = node.get(m.group(1));
            if (node == null) {
                return null;
            }
            Matcher index = Pattern.compile("\\[(\\d+)\\]").matcher(m.group(2));
            while (index.find()) {
                int i = Integer.parseInt(index.group(1));
                if (!node.isArray() || i < 1 || i > node.size()) {
                    return null;
                }
                node = node.get(i - 1);
            }
        }
        return node == null || node.isNull() || node.isContainer() ? null : node.asString();
    }

    /** Draft filters for the analysis: host variables, third-party and static removal, header stripping */
    ObjectNode suggestFilters(List<Exchange> exchanges, String productName) {
        ObjectNode out = mapper.createObjectNode();
        ArrayNode filters = out.putArray("filters");
        ArrayNode variables = out.putArray("projectVariables");
        ArrayNode hosts = hosts(exchanges);

        Set<String> names = new HashSet<>();
        List<JsonNode> firstParty = new ArrayList<>();
        hosts.forEach(h -> {
            if ("first-party".equals(h.get("kind").asString())) {
                firstParty.add(h);
            }
        });
        for (JsonNode h : firstParty) {
            String host = h.get("host").asString();
            String variable = firstParty.size() == 1 ? "host" : variableName("host_" + host.split("\\.")[0], names);
            names.add(variable);
            ObjectNode filter = filter("Host " + host + " to #{" + variable + "}", productName, true);
            // hostnames are letters, digits, dots and dashes: escaping the dots makes the name a regex for itself
            condition(filter, "Hostname", "Matches", host.replace(".", "\\."));
            action(filter, "replace", "host", "", "#{" + variable + "}");
            wrap(filters, "parameterize host", filter, h.get("requests").asInt() + " requests");
            ObjectNode v = variables.addObject();
            v.put("name", variable);
            v.put("recordedValue", host);
            v.put("note", "Set it in each project that runs the script, to the host of the environment under test");
        }

        List<String> thirdParty = new ArrayList<>();
        int thirdPartyRequests = 0;
        for (JsonNode h : hosts) {
            String kind = h.get("kind").asString();
            if ("third-party service".equals(kind)) {
                thirdParty.add(h.get("host").asString());
                thirdPartyRequests += h.get("requests").asInt();
            }
        }
        if (!thirdParty.isEmpty()) {
            ObjectNode filter = filter("Remove third-party services", productName, false);
            thirdParty.forEach(host -> condition(filter, "Hostname", "Contains", host));
            action(filter, "remove", "request", "", "");
            wrap(filters, "remove analytics, ads and monitoring", filter, thirdPartyRequests + " requests to " + thirdParty.size() + " hosts");
        }
        List<String> otherHosts = new ArrayList<>();
        hosts.forEach(h -> {
            if ("other".equals(h.get("kind").asString())) {
                otherHosts.add(h.get("host").asString() + " (" + h.get("requests").asInt() + ")");
            }
        });
        if (!otherHosts.isEmpty()) {
            out.set("hostsToDecide", mapper.valueToTree(otherHosts));
            out.put("hostsToDecideNote", "Neither first-party nor a known third-party service: ask the user whether to keep, parameterize or remove each");
        }

        long staticByPath = exchanges.stream().filter(e -> e.path != null && STATIC_PATH.matcher(e.path).matches()).count();
        if (staticByPath > 0) {
            ObjectNode filter = filter("Remove static assets", productName, true);
            condition(filter, "Path", "Matches", STATIC_PATH_REGEX);
            action(filter, "remove", "request", "", "");
            wrap(filters, "remove static assets (the browser cache serves most of them)", filter, staticByPath + " requests");
        }

        ArrayNode headers = headers(exchanges);
        if (!headers.isEmpty()) {
            ObjectNode filter = filter("Strip browser and tracing headers", productName, true);
            condition(filter, "Hostname", "Exist", "");
            headers.forEach(h -> action(filter, "remove", "requestHeader", h.get("header").asString(), ""));
            wrap(filters, "strip headers that describe the recording browser or trace one request", filter, headers.size() + " headers");
        }
        out.put("note", "Drafts only: nothing is created. Show them to the user, create the ones they want with "
                + "create_filter, check them with preview_filters, then apply_filters_to_script. Correlations are "
                + "script-specific: use analyze_script and apply_correlation for those.");
        return out;
    }

    private ObjectNode filter(String name, String productName, boolean allConditions) {
        ObjectNode filter = mapper.createObjectNode();
        filter.put("name", name);
        if (productName != null) {
            filter.put("productName", productName);
        }
        filter.put("allConditionsMustPass", allConditions);
        filter.put("filterType", "INTERNAL");
        filter.putArray("conditions");
        filter.putArray("actions");
        return filter;
    }

    private static void condition(ObjectNode filter, String scope, String condition, String value) {
        ObjectNode c = ((ArrayNode) filter.get("conditions")).addObject();
        c.put("scope", scope);
        c.put("condition", condition);
        c.put("value", value);
    }

    private static void action(ObjectNode filter, String action, String scope, String key, String value) {
        ObjectNode a = ((ArrayNode) filter.get("actions")).addObject();
        a.put("action", action);
        a.put("scope", scope);
        a.put("key", key);
        a.put("value", value);
    }

    private static void wrap(ArrayNode filters, String purpose, ObjectNode filter, String affects) {
        ObjectNode o = filters.addObject();
        o.put("purpose", purpose);
        o.put("affects", affects);
        o.set("filter", filter);
    }

    /** Values (raw and URL-encoded) that a correlation replaces with #{variable} */
    static Set<String> forms(String value) {
        Set<String> forms = new LinkedHashSet<>();
        forms.add(value);
        forms.add(URLEncoder.encode(value, StandardCharsets.UTF_8));
        return forms;
    }
}
