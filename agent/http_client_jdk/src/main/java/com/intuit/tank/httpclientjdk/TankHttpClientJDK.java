package com.intuit.tank.httpclientjdk;


/*
 * #%L
 * Intuit Tank Agent (apiharness)
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;


import com.intuit.tank.vm.settings.TankConfig;
import jakarta.annotation.Nonnull;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.http.AuthCredentials;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.http.TankCookie;
import com.intuit.tank.http.TankHttpClient;
import com.intuit.tank.http.TankHttpUtil;
import com.intuit.tank.http.TankWebSocket;
import com.intuit.tank.http.TankWebSocketClient;
import com.intuit.tank.http.TankHttpUtil.PartHolder;
import com.intuit.tank.logging.LogEventType;
import com.intuit.tank.vm.settings.AgentConfig;

public class TankHttpClientJDK implements TankHttpClient, TankWebSocketClient {

    private static final Logger LOG = LogManager.getLogger(TankHttpClientJDK.class);

    /**
     * Every JDK HttpClient instance owns a selector-manager platform thread, so
     * clients cannot be created per virtual user (or per proxy/timeout change)
     * without exhausting the agent's platform threads. Instead a small pool of
     * clients per connection configuration is shared by all virtual users and
     * lives for the life of the agent JVM. Cookies are applied per request from
     * each user's own CookieManager (a client-level cookieHandler would be
     * shared too), which requires following redirects manually so each hop
     * still sends and stores that user's cookies.
     */
    private static final int CLIENT_POOL_SIZE = Integer.getInteger("tank.http.jdk.client.pool.size",
            Math.max(2, Runtime.getRuntime().availableProcessors()));

    /** Matches the JDK's default redirect retry limit (jdk.httpclient.redirects.retrylimit). */
    private static final int MAX_REDIRECTS = Integer.getInteger("tank.http.jdk.redirect.limit", 5);

    /**
     * Shared across all client instances so request processing runs on virtual
     * threads instead of each client's default cached pool of platform threads.
     */
    private static final ExecutorService SHARED_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private static final ConcurrentHashMap<ClientConfig, HttpClient[]> CLIENT_POOLS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_SLOT = new AtomicInteger();

    private record ClientConfig(long connectTimeoutMs, String proxyHost, int proxyPort) {}

    private final CookieManager cookieManager = new CookieManager();
    private final Collection<String> mimeTypes = new TankConfig().getAgentConfig().getTextMimeTypeRegex();
    /** Fixed pool slot per virtual user so a user keeps the same client (and its connections) across requests. */
    private final int slot = Math.floorMod(NEXT_SLOT.getAndIncrement(), CLIENT_POOL_SIZE);

    private long connectTimeoutMs = 30_000L;
    private String proxyHost;
    private int proxyPort = -1;
    private HttpClient httpclient;

    /**
     * no-arg constructor for client
     */
    public TankHttpClientJDK() {
        cookieManager.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
    }

    public Object createHttpClient() { return null; }

    public void setHttpClient(Object httpClient) {}

    public void setConnectionTimeout(long connectionTimeout) {
        if (connectionTimeout != connectTimeoutMs) {
            connectTimeoutMs = connectionTimeout;
            httpclient = null;
        }
    }

    /**
     * Resolves the shared client for this user's connection settings, building
     * it lazily so repeated setProxy/setConnectionTimeout calls before (or
     * between) requests never construct throwaway clients.
     */
    private HttpClient client() {
        if (httpclient == null) {
            ClientConfig config = new ClientConfig(connectTimeoutMs, proxyHost, proxyPort);
            HttpClient[] pool = CLIENT_POOLS.computeIfAbsent(config, k -> new HttpClient[CLIENT_POOL_SIZE]);
            synchronized (pool) {
                if (pool[slot] == null) {
                    pool[slot] = newClient(config);
                }
                httpclient = pool[slot];
            }
        }
        return httpclient;
    }

    private static HttpClient newClient(ClientConfig config) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .executor(SHARED_EXECUTOR)
                .connectTimeout(Duration.ofMillis(config.connectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER);
        if (config.proxyHost() != null) {
            builder.proxy(ProxySelector.of(new InetSocketAddress(config.proxyHost(), config.proxyPort())));
        }
        return builder.build();
    }

    /**
     * Ends this virtual user's session. The underlying HttpClient is shared
     * with other users and must not be closed here.
     */
    @Override
    public void close() {
        cookieManager.getCookieStore().removeAll();
        httpclient = null;
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doGet(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doGet(BaseRequest request) {
        HttpRequest.Builder httpget = HttpRequest.newBuilder(URI.create(request.getRequestUrl()));
        request.getHeaderInformation().forEach(httpget::header);
        sendRequest(request, httpget.build(), request.getBody());
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doPut(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doPut(BaseRequest request) {
        String requestBody = request.getBody();
        HttpRequest.Builder httpput = HttpRequest.newBuilder(URI.create(request.getRequestUrl()));
        if (request.getContentType().toLowerCase().startsWith(BaseRequest.CONTENT_TYPE_MULTIPART)) {
            String boundary = new BigInteger(256, new Random()).toString();
            httpput.PUT(ofMimeMultipartData(request, boundary))
                    .header("Content-Type", "multipart/form-data;boundary=" + boundary);
        } else {
            httpput.PUT(HttpRequest.BodyPublishers.ofString(requestBody))
                    .header("Content-Type", request.getContentType());
        }
        request.getHeaderInformation().forEach(httpput::header);
        sendRequest(request, httpput.build(), requestBody);
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doDelete(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doDelete(BaseRequest request) {
        HttpRequest.Builder httpdelete = HttpRequest.newBuilder(URI.create(request.getRequestUrl())).DELETE();
        request.getHeaderInformation().forEach(httpdelete::header);
        sendRequest(request, httpdelete.build(), request.getBody());
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doOptions(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doOptions(BaseRequest request) {
        HttpRequest.Builder httpoptions = HttpRequest.newBuilder(URI.create(request.getRequestUrl()))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody());
        request.getHeaderInformation().forEach(httpoptions::header);
        sendRequest(request, httpoptions.build(), request.getBody());
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doPost(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doPost(BaseRequest request) {
        String requestBody = request.getBody();
        HttpRequest.Builder httppost = HttpRequest.newBuilder(URI.create(request.getRequestUrl()));
        if (request.getContentType().toLowerCase().startsWith(BaseRequest.CONTENT_TYPE_MULTIPART)) {
            String boundary = new BigInteger(256, new Random()).toString();
            httppost.POST(ofMimeMultipartData(request, boundary))
                    .header("Content-Type", "multipart/form-data;boundary=" + boundary);
        } else {
            httppost.POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .header("Content-Type", request.getContentType());
        }
        request.getHeaderInformation().forEach(httppost::header);
        sendRequest(request, httppost.build(), requestBody);
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#doPatch(com.intuit.tank.http.
     * BaseRequest)
     */
    @Override
    public void doPatch(BaseRequest request) {
        String requestBody = request.getBody();
        HttpRequest.Builder httpPatch = HttpRequest.newBuilder(URI.create(request.getRequestUrl()));
        if (request.getContentType().toLowerCase().startsWith(BaseRequest.CONTENT_TYPE_MULTIPART)) {
            String boundary = new BigInteger(256, new Random()).toString();
            httpPatch.method("PATCH", ofMimeMultipartData(request, boundary))
                    .header("Content-Type", "multipart/form-data;boundary=" + boundary);
        } else {
            httpPatch.method("PATCH", HttpRequest.BodyPublishers.ofString(requestBody))
                    .header("Content-Type", request.getContentType());
        }
        request.getHeaderInformation().forEach(httpPatch::header);
        sendRequest(request, httpPatch.build(), requestBody);
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * com.intuit.tank.http.TankHttpClient#addAuth(com.intuit.tank.http.
     * AuthCredentials)
     */
    @Override
    public void addAuth(AuthCredentials creds) {}

    /**
     *
     */
    @Override
    public void setCookie(TankCookie cookie) {
        HttpCookie sessionCookie = new HttpCookie(cookie.getName(), cookie.getValue());
        sessionCookie.setDomain(cookie.getDomain());
        sessionCookie.setPath(cookie.getPath());
        // HttpCookie defaults to version 1 (RFC 2965), which serializes with $Version/$Path
        // noise; version 0 sends the plain name=value form servers expect
        sessionCookie.setVersion(0);

        cookieManager.getCookieStore().add(URI.create(cookie.getDomain()), sessionCookie);
    }

    /*
     * (non-Javadoc)
     *
     * @see com.intuit.tank.http.TankHttpClient#clearSession()
     */
    @Override
    public void clearSession() {
        cookieManager.getCookieStore().removeAll();
    }

    @Override
    public void setProxy(String proxyhost, int proxyport) {
        String newHost = StringUtils.isNotBlank(proxyhost) ? proxyhost : null;
        int newPort = newHost != null ? proxyport : -1;
        if (!Objects.equals(newHost, proxyHost) || newPort != proxyPort) {
            proxyHost = newHost;
            proxyPort = newPort;
            httpclient = null;
        }
    }

    /**
     * Headers the JDK sets itself for a WebSocket handshake and refuses to take from the caller. Sec-WebSocket-Protocol
     * is passed through {@link WebSocket.Builder#subprotocols} instead.
     */
    private static final Set<String> WEBSOCKET_MANAGED_HEADERS = Set.of("connection", "upgrade", "host",
            "content-length", "expect", "cookie", "sec-websocket-accept", "sec-websocket-extensions",
            "sec-websocket-key", "sec-websocket-protocol", "sec-websocket-version");

    /**
     * Opens a WebSocket on this user's shared client, so it uses the same proxy as the user's HTTP requests. The
     * user's cookies are sent with the handshake. The JDK does not expose the handshake response when the upgrade
     * succeeds, so cookies the server sets on a successful handshake are not stored.
     */
    @Override
    public TankWebSocket openWebSocket(BaseRequest request, long timeoutMs) {
        if (request.getResponse() == null) {
            request.setResponse(TankHttpUtil.newResponseObject(""));
        }
        final BaseResponse response = request.getResponse();
        String url = null;
        long startTime = System.currentTimeMillis();
        request.setTimestamp(new Date(startTime));
        JdkTankWebSocket socket = new JdkTankWebSocket();
        try {
            URI uri = request.buildWebSocketUri();
            url = uri.toString();
            WebSocket.Builder builder = client().newWebSocketBuilder().connectTimeout(Duration.ofMillis(timeoutMs));
            Map<String, String> headers = request.getHeaderInformation();
            headers.forEach((name, value) -> {
                if (!WEBSOCKET_MANAGED_HEADERS.contains(name.toLowerCase())) {
                    builder.header(name, value);
                }
            });
            String[] subprotocols = headers.entrySet().stream()
                    .filter(header -> "sec-websocket-protocol".equalsIgnoreCase(header.getKey()))
                    .flatMap(header -> Arrays.stream(header.getValue().split(",")))
                    .map(String::trim).filter(StringUtils::isNotEmpty)
                    .toArray(String[]::new);
            if (subprotocols.length > 0) {
                builder.subprotocols(subprotocols[0], Arrays.copyOfRange(subprotocols, 1, subprotocols.length));
            }
            String cookieHeader = webSocketCookieHeader(uri, headers);
            if (!cookieHeader.isEmpty()) {
                builder.header("Cookie", cookieHeader);
            }
            request.logRequest(url, "", "WEBSOCKET", headers, List.of(), false);

            WebSocket webSocket = builder.buildAsync(uri, socket).get(timeoutMs, TimeUnit.MILLISECONDS);
            socket.attach(webSocket);
            response.setHttpCode(101);
            response.setHttpMessage("Switching Protocols");
            if (StringUtils.isNotEmpty(webSocket.getSubprotocol())) {
                response.setHeader("Sec-WebSocket-Protocol", webSocket.getSubprotocol());
            }
            return socket;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WebSocketHandshakeException refused) {
                HttpResponse<?> refusal = refused.getResponse();
                response.setHttpCode(refusal.statusCode());
                response.setHttpMessage(refusal.version().name());
                refusal.headers().map().forEach((name, values) -> {
                    if (!name.equalsIgnoreCase(":status")) {
                        response.setHeader(name, StringUtils.join(values, ','));
                    }
                });
                LOG.warn(request.getLogUtil().getLogMessage("WebSocket handshake to " + url + " refused with status "
                        + refusal.statusCode(), LogEventType.IO));
            } else {
                LOG.error(request.getLogUtil().getLogMessage("Could not open WebSocket to " + url + " |  error: "
                        + e.getCause(), LogEventType.IO), e.getCause());
            }
        } catch (TimeoutException e) {
            LOG.error(request.getLogUtil().getLogMessage("WebSocket handshake to " + url + " timed out after "
                    + timeoutMs + " ms", LogEventType.IO));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOG.error(request.getLogUtil().getLogMessage("Could not open WebSocket to " + url + " |  error: " + e,
                    LogEventType.IO), e);
        } finally {
            response.setResponseTime(System.currentTimeMillis() - startTime);
        }
        socket.abort();
        return null;
    }

    /** The script's own Cookie header, if any, followed by this user's stored cookies for the handshake URL. */
    private String webSocketCookieHeader(URI uri, Map<String, String> headers) {
        List<String> cookies = new ArrayList<>();
        headers.forEach((name, value) -> {
            if ("cookie".equalsIgnoreCase(name) && StringUtils.isNotBlank(value)) {
                cookies.add(value);
            }
        });
        try {
            // the cookie store matches on http/https, so look cookies up under the equivalent HTTP URL
            URI httpUri = new URI("wss".equalsIgnoreCase(uri.getScheme()) ? "https" : "http", uri.getUserInfo(),
                    uri.getHost(), uri.getPort(), uri.getPath(), uri.getQuery(), null);
            cookies.addAll(cookieManager.get(httpUri, Map.of()).getOrDefault("Cookie", Collections.emptyList()));
        } catch (IOException | URISyntaxException e) {
            LOG.warn("Could not apply cookies to WebSocket handshake " + uri + ": " + e);
        }
        return String.join("; ", cookies);
    }

    private void sendRequest(BaseRequest request, @Nonnull HttpRequest method, String requestBody) {
        String uri = null;
        long waitTime = 0L;

        try {
            uri = method.uri().toString();
            if (LOG.isDebugEnabled()) LOG.debug(request.getLogUtil().getLogMessage(
                    "About to " + method.method() + " request to " + uri + " with requestBody  " + requestBody, LogEventType.Informational));
            List<String> cookies = cookieManager.getCookieStore().getCookies().stream().map(httpcookie -> "REQUEST COOKIE: " + httpcookie.toString()).collect(Collectors.toList());
            request.logRequest(uri, requestBody, method.method(), request.getHeaderInformation(), cookies, false);
            long startTime = System.currentTimeMillis();
            request.setTimestamp(new Date(startTime));
            HttpResponse<InputStream> response = send(method);

            // Read response body:
            byte[] responseBody = new byte[0];

            // CRITICAL: Always consume response stream if present, regardless of status code
            // This prevents connection leaks that cause CLOSE-WAIT states
            InputStream responseStream = response.body();
            if (responseStream != null) {
                try (InputStream is = responseStream) {
                    String contentTypeHeader = response.headers().firstValue("Content-Type").orElse("");
                    if (checkContentType(contentTypeHeader)) {
                        responseBody = is.readAllBytes();
                    } else {
                        // Still consume the stream even if we don't keep the data
                        byte[] buffer = new byte[8192];
                        while (is.read(buffer) != -1) {
                            // Drain stream to ensure connection can be reused
                        }
                    }
                } catch (IOException | NullPointerException e) {
                    LOG.warn(request.getLogUtil().getLogMessage("Could not get response body: " + e));
                    // Note: JDK HttpClient handles connection cleanup automatically with try-with-resources
                }
            }

            waitTime = System.currentTimeMillis() - startTime;
            processResponse(responseBody, waitTime, request, response.version().name(), response.statusCode(), response.headers());
        } catch (UnknownHostException uhex) {
            LOG.error(request.getLogUtil().getLogMessage("UnknownHostException to url: " + uri + " |  error: " + uhex.toString(), LogEventType.IO), uhex);
        } catch (SocketException sex) {
            LOG.error(request.getLogUtil().getLogMessage("SocketException to url: " + uri + " |  error: " + sex.toString(), LogEventType.IO), sex);
        } catch (Exception ex) {
            LOG.error(request.getLogUtil().getLogMessage("Could not do " + method.method() + " to url " + uri + " |  error: " + ex.toString(), LogEventType.IO), ex);
            throw new RuntimeException(ex);
        } finally {
            if (method.method().equalsIgnoreCase("post") && request.getLogUtil().getAgentConfig().getLogPostResponse()) {
                LOG.info(request.getLogUtil().getLogMessage(
                        "Response from POST to " + request.getRequestUrl() + " got status code " + request.getResponse().getHttpCode() + " BODY { " + request.getResponse().getBody() + " }",
                        LogEventType.Informational));
            }
        }
        if (waitTime != 0) {
            doWaitDueToLongResponse(request, waitTime, uri);
        }
    }

    /**
     * Sends the request on the shared client, applying this user's cookies to
     * each hop and following redirects manually (mirroring the semantics of
     * HttpClient.Redirect.ALWAYS, which cannot be used on a shared client
     * because redirect hops would bypass per-user cookie handling).
     */
    private HttpResponse<InputStream> send(HttpRequest initial) throws IOException, InterruptedException {
        HttpRequest current = withCookieHeader(initial);
        HttpResponse<InputStream> response = client().send(current, HttpResponse.BodyHandlers.ofInputStream());
        int hops = 0;
        while (isRedirect(response.statusCode()) && hops++ < MAX_REDIRECTS) {
            storeCookies(response);
            Optional<String> location = response.headers().firstValue("location");
            if (location.isEmpty()) {
                break;
            }
            drain(response);
            URI target = response.uri().resolve(location.get());
            current = withCookieHeader(redirectedRequest(current, response.statusCode(), target));
            response = client().send(current, HttpResponse.BodyHandlers.ofInputStream());
        }
        storeCookies(response);
        return response;
    }

    private static boolean isRedirect(int statusCode) {
        return statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308;
    }

    private static HttpRequest redirectedRequest(HttpRequest prior, int statusCode, URI target) {
        // 303 (and 301/302 for POST) redirect as GET without a body; 307/308 keep method and body
        boolean switchToGet = statusCode == 303
                || ((statusCode == 301 || statusCode == 302) && "POST".equals(prior.method()));
        HttpRequest.Builder builder = HttpRequest.newBuilder(prior, (name, value) ->
                !"Cookie".equalsIgnoreCase(name) && !(switchToGet && "Content-Type".equalsIgnoreCase(name)));
        builder.uri(target);
        if (switchToGet) {
            builder.GET();
        }
        return builder.build();
    }

    private HttpRequest withCookieHeader(HttpRequest request) {
        try {
            List<String> cookies = cookieManager.get(request.uri(), request.headers().map())
                    .getOrDefault("Cookie", Collections.emptyList());
            if (cookies.isEmpty()) {
                return request;
            }
            return HttpRequest.newBuilder(request, (name, value) -> true)
                    .header("Cookie", String.join("; ", cookies))
                    .build();
        } catch (IOException e) {
            LOG.warn("Could not apply cookies to request " + request.uri() + ": " + e);
            return request;
        }
    }

    private void storeCookies(HttpResponse<?> response) {
        try {
            cookieManager.put(response.uri(), response.headers().map());
        } catch (IOException e) {
            LOG.warn("Could not store cookies from response " + response.uri() + ": " + e);
        }
    }

    private static void drain(HttpResponse<InputStream> response) {
        InputStream body = response.body();
        if (body != null) {
            try (InputStream is = body) {
                is.transferTo(OutputStream.nullOutputStream());
            } catch (IOException e) {
                // connection just won't be reused
            }
        }
    }

    /**
     * Checks content-type to filter whether to assign the response data to responseBody
     *
     * @param contentType
     */
    private boolean checkContentType(String contentType) {
        return mimeTypes.stream().anyMatch(contentType::matches);
    }

    /**
     * Wait for the amount of time it took to get a response from the system if
     * the response time is over some threshold specified in the properties
     * file. This will ensure users don't bunch up together after a blip on the
     * system under test
     *
     * @param request
     * @param responseTime
     *            - response time of the request; this will also be the time to
     *            sleep
     * @param uri
     */
    private void doWaitDueToLongResponse(BaseRequest request, long responseTime, String uri) {
        try {
            AgentConfig config = request.getLogUtil().getAgentConfig();
            long maxAgentResponseTime = config.getMaxAgentResponseTime();
            if (maxAgentResponseTime < responseTime) {
                LOG.warn(request.getLogUtil().getLogMessage("Response time too slow"));
                Thread.sleep(Math.min(config.getMaxAgentWaitTime(), responseTime));
            }
        } catch (InterruptedException e) {
            LOG.warn("Interrupted", e);
        }
    }

    /**
     * Process the response data
     */
    private void processResponse(byte[] bResponse, long waitTime, BaseRequest request, String message, int httpCode, HttpHeaders headers) {
        BaseResponse response = request.getResponse();
        try {
            if (response == null) {
                // Create new response object based on content-type
                String contentType = headers.map().entrySet().stream()
                        .filter(h -> "content-type".equalsIgnoreCase(h.getKey()))
                        .map(Map.Entry::getValue)
                        .map(list -> StringUtils.join(list, ','))
                        .findFirst().orElse("");
                response = TankHttpUtil.newResponseObject(contentType);
                request.setResponse(response);
            }

            // Get response detail information
            response.setHttpMessage(message);
            response.setHttpCode(httpCode);

            // Get response header information
            for (Map.Entry<String, List<String>> header : headers.map().entrySet()) {
                if (!header.getKey().equalsIgnoreCase(":status")) {
                    response.setHeader(header.getKey(), StringUtils.join(header.getValue(), ','));
                }
            }

            // Extract Proxy response/service time header
            List<String> proxyResponseTimeHeaders = headers.map().get("x-envoy-upstream-service-time");
            if (proxyResponseTimeHeaders != null && !proxyResponseTimeHeaders.isEmpty()) {
                try {
                    long proxyResponseTime = Long.parseLong(proxyResponseTimeHeaders.get(0));
                    response.setProxyResponseTime(proxyResponseTime);
                } catch (NumberFormatException e) {
                    LOG.warn("could not parse proxy service time header: {}", proxyResponseTimeHeaders.get(0));
                    response.setProxyResponseTime(-1);
                }
            } else {
                response.setProxyResponseTime(-1);
            }

            List<HttpCookie> cookies = cookieManager.getCookieStore().getCookies();
            if (!cookies.isEmpty()) {
                for (HttpCookie cookie : cookies) {
                    response.setCookie(cookie.getName(), cookie.getValue());
                }
            }
            response.setResponseTime(waitTime);

            String contentEncoding = response.getHttpHeader("Content-Encoding");
            try {
                bResponse = TankHttpUtil.decodeContent(bResponse, contentEncoding);
            } catch (IOException e) {
                LOG.warn("Failed to decompress response with encoding '{}': {}", contentEncoding, e.getMessage());
            }
            response.setResponseBody(bResponse);

        } catch (Exception ex) {
            LOG.warn("Unable to get response: " + ex.getMessage());
        } finally {
            if (LOG.isDebugEnabled()) {
                LOG.debug("******** RESPONSE ***********");
                LOG.debug(response.getLogMsg());
            }
        }
    }

    private HttpRequest.BodyPublisher ofMimeMultipartData(BaseRequest request, String boundary) {
        // Result request body
        List<byte[]> byteArrays = new ArrayList<>();
        // Separator with boundary
        byte[] separator = ("--" + boundary + "\r\nContent-Disposition: form-data; name=").getBytes(StandardCharsets.UTF_8);
        // Iterating over data parts
        for (PartHolder part : TankHttpUtil.getPartsFromBody(request)) {
            // Opening boundary
            byteArrays.add(separator);
            byteArrays.add(("\"" + part.getPartName() + "\"\r\n\r\n" + part.getBodyAsString() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        // Closing boundary
        byteArrays.add(("--" + boundary + "--").getBytes(StandardCharsets.UTF_8));
        // Serializing as byte array
        return HttpRequest.BodyPublishers.ofByteArrays(byteArrays);
    }
}
