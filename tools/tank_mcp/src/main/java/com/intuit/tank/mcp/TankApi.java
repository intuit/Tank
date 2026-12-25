/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A thin client for the Tank controller's /v2 API. It passes JSON through unchanged, so the tools return exactly what
 * the API documents, and it never puts the token in a result or an error.
 */
public class TankApi {

    private static final Duration TIMEOUT = Duration.ofMinutes(5);

    private final String baseUrl;
    private final String token;
    private final HttpClient client;
    private final JsonMapper mapper;

    public TankApi(String baseUrl, String token, JsonMapper mapper) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("TANK_URL is not set");
        }
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("TANK_TOKEN is not set");
        }
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.token = token;
        this.mapper = mapper;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public JsonNode getJson(String path) {
        return parse(send(request(path).GET().build()));
    }

    public String getText(String path) {
        return send(request(path).GET().build());
    }

    public JsonNode postJson(String path, Object body) {
        return parse(send(withJson(request(path), "POST", body)));
    }

    /** For endpoints that answer with plain text, such as POST /v2/filters/apply-filters/{scriptId} */
    public String postJsonForText(String path, Object body) {
        return send(withJson(request(path), "POST", body));
    }

    public JsonNode putJson(String path, Object body) {
        return parse(send(withJson(request(path), "PUT", body)));
    }

    /** Saves a binary download, such as a tool jar, to file (through a temp file, so a failed download leaves nothing) */
    public void download(String path, Path file) throws IOException {
        HttpRequest request = request(path).GET().build();
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = Files.createTempFile(file.toAbsolutePath().getParent(), "download", ".tmp");
        try {
            HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(temp));
            if (response.statusCode() >= 300) {
                String body = TankApi.abbreviate(Files.readString(temp), 500);
                throw new TankApiException(response.statusCode(), "GET " + path + " returned " + response.statusCode()
                        + (response.statusCode() == 404 ? " (this Tank was built without -P release, so it has no tools)" : ": " + scrub(body)));
            }
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TankApiException(0, "Interrupted");
        } catch (java.net.ConnectException e) {
            throw new TankApiException(0, "GET " + path + " failed: ConnectException");
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    String token() {
        return token;
    }

    /** POSTs one file as the multipart field "file" */
    public JsonNode postFile(String path, Path file) throws IOException {
        String boundary = "----tank-mcp-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String fileName = file.getFileName().toString().replace("\"", "");
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(Files.readAllBytes(file));
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = request(path)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return parse(send(request));
    }

    /** Builds a path with an encoded query string; null values are left out and lists become repeated keys */
    public static String path(String path, Map<String, ?> query) {
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, ?> entry : query.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Iterable<?> values) {
                for (Object v : values) {
                    joiner.add(encode(entry.getKey()) + "=" + encode(String.valueOf(v)));
                }
            } else if (value != null) {
                joiner.add(encode(entry.getKey()) + (value.toString().isEmpty() ? "" : "=" + encode(value.toString())));
            }
        }
        return joiner.length() == 0 ? path : path + "?" + joiner;
    }

    public static Map<String, Object> query() {
        return new LinkedHashMap<>();
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json, text/plain, application/xml");
    }

    private HttpRequest withJson(HttpRequest.Builder builder, String method, Object body) {
        String json = body instanceof String s ? s : mapper.writeValueAsString(body);
        return builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private String send(HttpRequest request) {
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new TankApiException(0, request.method() + " " + request.uri().getPath() + " failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : scrub(e.getMessage())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TankApiException(0, "Interrupted");
        }
        if (response.statusCode() >= 300) {
            throw new TankApiException(response.statusCode(), request.method() + " " + request.uri().getPath()
                    + " returned " + response.statusCode() + ": " + scrub(abbreviate(response.body(), 2000)));
        }
        return response.body();
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return mapper.nullNode();
        }
        try {
            return mapper.readTree(body);
        } catch (RuntimeException e) {
            // some endpoints answer with plain text
            return mapper.getNodeFactory().stringNode(body);
        }
    }

    private String scrub(String text) {
        return text == null ? null : text.replace(token, "<token>");
    }

    static String abbreviate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max) + "...[" + (text.length() - max) + " more characters]";
    }

    /** A failed call; status is 0 when Tank could not be reached */
    public static class TankApiException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final int status;

        public TankApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }
}
