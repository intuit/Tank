package com.intuit.tank.httpclientjdk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;

import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.TankCookie;
import com.intuit.tank.http.TankWebSocket;

/**
 * Runs the JDK client's WebSocket support against an embedded Jetty server (WireMock cannot stub WebSockets).
 */
public class TankHttpClientJDKWebSocketTest {

    private static final long TIMEOUT_MS = 5_000;

    private Server server;
    private int port;

    /**
     * Greets with the handshake's cookie, subprotocol and X-Test header, then answers each text message "x" with
     * "echo:x", "burst" with three messages, "bye" by closing, and echoes binary messages.
     */
    public static class EchoEndpoint implements Session.Listener.AutoDemanding {
        private final String greeting;
        private Session session;

        EchoEndpoint(String greeting) {
            this.greeting = greeting;
        }

        @Override
        public void onWebSocketOpen(Session session) {
            this.session = session;
            session.sendText(greeting, Callback.NOOP);
        }

        @Override
        public void onWebSocketText(String message) {
            if ("burst".equals(message)) {
                session.sendText("one", Callback.from(() -> session.sendText("two",
                        Callback.from(() -> session.sendText("three", Callback.NOOP), t -> { })), t -> { }));
            } else if ("bye".equals(message)) {
                session.close();
            } else {
                session.sendText("echo:" + message, Callback.NOOP);
            }
        }

        @Override
        public void onWebSocketBinary(ByteBuffer payload, Callback callback) {
            ByteBuffer copy = ByteBuffer.allocate(payload.remaining());
            copy.put(payload).flip();
            callback.succeed();
            session.sendBinary(copy, Callback.NOOP);
        }
    }

    @BeforeEach
    public void startServer() throws Exception {
        server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setPort(0);
        server.addConnector(connector);
        server.setHandler(WebSocketUpgradeHandler.from(server, container ->
                container.addMapping("/*", (upgradeRequest, upgradeResponse, callback) -> {
                    if (upgradeRequest.getHttpURI().getPath().startsWith("/deny")) {
                        Response.writeError(upgradeRequest, upgradeResponse, callback, HttpStatus.FORBIDDEN_403);
                        return null;
                    }
                    if (upgradeRequest.getSubProtocols().contains("chat.v2")) {
                        upgradeResponse.setAcceptedSubProtocol("chat.v2");
                    }
                    return new EchoEndpoint("welcome cookie=" + upgradeRequest.getHeaders().get(HttpHeader.COOKIE)
                            + " test=" + upgradeRequest.getHeaders().get("X-Test")
                            + " query=" + upgradeRequest.getHttpURI().getQuery());
                })));
        server.start();
        port = connector.getLocalPort();
    }

    @AfterEach
    public void stopServer() throws Exception {
        server.stop();
    }

    private BaseRequest request(TankHttpClientJDK client, String path) {
        BaseRequest request = new MockBaseRequest(client);
        request.setProtocol("ws");
        // not "localhost": the JDK cookie store never matches a cookie domain without a dot
        request.setHost("127.0.0.1");
        request.setPort(port);
        request.setPath(path);
        return request;
    }

    @Test
    public void connectSendsHeadersCookiesAndQueryAndReports101() throws Exception {
        TankHttpClientJDK client = new TankHttpClientJDK();
        client.setCookie(TankCookie.builder().withName("session").withValue("abc")
                .withDomain("127.0.0.1").withPath("/").build());
        BaseRequest request = request(client, "/socket");
        request.addHeader("X-Test", "yes");
        request.addHeader("Sec-WebSocket-Protocol", "chat.v1, chat.v2");
        // headers the JDK sets itself must be dropped rather than fail the handshake
        request.addHeader("Sec-WebSocket-Key", "recorded-key");
        request.addHeader("Upgrade", "websocket");
        request.addURLVariable("room", "42");

        TankWebSocket socket = client.openWebSocket(request, TIMEOUT_MS);

        assertNotNull(socket);
        assertTrue(socket.isOpen());
        assertEquals(101, request.getResponse().getHttpCode());
        assertEquals("chat.v2", request.getResponse().getHttpHeader("Sec-WebSocket-Protocol"));
        assertEquals("ws://127.0.0.1:" + port + "/socket?room=42", request.getRequestUrl());
        assertNotNull(request.getTimeStamp());
        assertEquals("welcome cookie=session=abc test=yes query=room=42",
                socket.awaitMessage(null, TIMEOUT_MS).text());
        socket.abort();
    }

    @Test
    public void textAndBinaryMessagesRoundTrip() throws Exception {
        TankHttpClientJDK client = new TankHttpClientJDK();
        TankWebSocket socket = client.openWebSocket(request(client, "/socket"), TIMEOUT_MS);
        socket.awaitMessage("welcome", TIMEOUT_MS);

        socket.sendText("hello", TIMEOUT_MS);
        TankWebSocket.Message text = socket.awaitMessage(null, TIMEOUT_MS);
        assertFalse(text.binary());
        assertEquals("echo:hello", text.text());

        byte[] bytes = { 0, 1, 2, (byte) 0xff };
        socket.sendBinary(bytes, TIMEOUT_MS);
        TankWebSocket.Message binary = socket.awaitMessage(null, TIMEOUT_MS);
        assertTrue(binary.binary());
        assertArrayEquals(bytes, binary.data());
        socket.abort();
    }

    @Test
    public void awaitTakesTheMatchingMessageAndKeepsTheOthersBuffered() throws Exception {
        TankHttpClientJDK client = new TankHttpClientJDK();
        TankWebSocket socket = client.openWebSocket(request(client, "/socket"), TIMEOUT_MS);

        socket.sendText("burst", TIMEOUT_MS);

        assertEquals("three", socket.awaitMessage("thr", TIMEOUT_MS).text());
        // the earlier messages were not consumed by the wait for "three"
        assertTrue(socket.awaitMessage(null, TIMEOUT_MS).text().startsWith("welcome"));
        assertEquals("one", socket.awaitMessage(null, TIMEOUT_MS).text());
        assertEquals("two", socket.awaitMessage(null, TIMEOUT_MS).text());
        socket.abort();
    }

    @Test
    public void awaitReturnsNullOnTimeoutAndWhenTheServerCloses() throws Exception {
        TankHttpClientJDK client = new TankHttpClientJDK();
        TankWebSocket socket = client.openWebSocket(request(client, "/socket"), TIMEOUT_MS);
        socket.awaitMessage("welcome", TIMEOUT_MS);

        long start = System.currentTimeMillis();
        assertNull(socket.awaitMessage("never sent", 200));
        assertTrue(System.currentTimeMillis() - start >= 200);
        assertTrue(socket.isOpen());

        socket.sendText("bye", TIMEOUT_MS);
        // returns as soon as the close arrives rather than waiting out the timeout
        start = System.currentTimeMillis();
        assertNull(socket.awaitMessage("never sent", 30_000));
        assertTrue(System.currentTimeMillis() - start < 10_000);
        assertFalse(socket.isOpen());
        assertThrows(IOException.class, () -> socket.sendText("too late", TIMEOUT_MS));
    }

    @Test
    public void closeCompletesTheCloseHandshake() throws Exception {
        TankHttpClientJDK client = new TankHttpClientJDK();
        TankWebSocket socket = client.openWebSocket(request(client, "/socket"), TIMEOUT_MS);

        assertTrue(socket.close(1000, TIMEOUT_MS));
        assertFalse(socket.isOpen());
    }

    @Test
    public void refusedHandshakeReportsTheServersStatus() {
        TankHttpClientJDK client = new TankHttpClientJDK();
        BaseRequest request = request(client, "/deny");

        TankWebSocket socket = client.openWebSocket(request, TIMEOUT_MS);

        assertNull(socket);
        assertEquals(403, request.getResponse().getHttpCode());
    }

    @Test
    public void unreachableServerLeavesTheStatusUnset() throws Exception {
        server.stop();
        TankHttpClientJDK client = new TankHttpClientJDK();
        BaseRequest request = request(client, "/socket");

        TankWebSocket socket = client.openWebSocket(request, TIMEOUT_MS);

        assertNull(socket);
        assertEquals(-1, request.getResponse().getHttpCode());
    }
}
