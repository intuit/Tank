package com.intuit.tank.proxy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileReader;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import javax.security.auth.x500.X500Principal;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.owasp.proxy.daemon.LoopAvoidingTargetedConnectionHandler;
import org.owasp.proxy.daemon.Proxy;
import org.owasp.proxy.daemon.ServerGroup;
import org.owasp.proxy.daemon.TargetedConnectionHandler;
import org.owasp.proxy.http.MutableRequestHeader;
import org.owasp.proxy.http.MutableResponseHeader;
import org.owasp.proxy.http.RequestHeader;
import org.owasp.proxy.http.server.BufferedMessageInterceptor;
import org.owasp.proxy.http.server.DefaultHttpRequestHandler;
import org.owasp.proxy.http.server.HttpProxyConnectionHandler;
import org.owasp.proxy.http.server.HttpRequestHandler;
import org.owasp.proxy.socks.SocksConnectionHandler;
import org.owasp.proxy.ssl.AutoGeneratingContextSelector;
import org.owasp.proxy.ssl.SSLConnectionHandler;

import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.conversation.WebSocketMessage;
import com.intuit.tank.conversation.WebSocketMessage.Direction;
import com.intuit.tank.conversation.WebSocketMessage.Type;
import com.intuit.tank.entity.Application;
import com.intuit.tank.handler.BufferingHttpRequestHandler;
import com.intuit.tank.proxy.config.ProxyConfiguration;
import com.intuit.tank.proxy.table.TransactionRecordedListener;
import com.intuit.tank.util.HeaderParser;
import com.intuit.tank.util.WebConversationJaxbParseXML;

/**
 * Drives a real WebSocket conversation through the recording proxy, wired as the proxy application wires it, and
 * checks both that the conversation works and what ends up in the recording.
 */
public class WebSocketRecordingTest {

    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path tempDir;

    private Server server;
    private int serverPort;
    private Proxy proxy;
    private int proxyPort;
    private Application application;
    private File recording;
    private final List<Object> recorded = new CopyOnWriteArrayList<>();

    /** Answers a text message "x" with "echo:x" and echoes binary messages. */
    public static class EchoEndpoint implements Session.Listener.AutoDemanding {
        private Session session;

        @Override
        public void onWebSocketOpen(Session session) {
            this.session = session;
        }

        @Override
        public void onWebSocketText(String message) {
            session.sendText("echo:" + message, Callback.NOOP);
        }

        @Override
        public void onWebSocketBinary(ByteBuffer payload, Callback callback) {
            ByteBuffer copy = ByteBuffer.allocate(payload.remaining());
            copy.put(payload).flip();
            callback.succeed();
            session.sendBinary(copy, Callback.NOOP);
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @BeforeEach
    public void start() throws Exception {
        // as ProxyApp.main does: the proxy's certificate authority is built with BouncyCastle
        java.security.Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());

        server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setPort(0);
        server.addConnector(connector);
        server.setHandler(WebSocketUpgradeHandler.from(server, container -> {
            container.setMaxBinaryMessageSize(1024 * 1024);
            container.addMapping("/echo", (upgradeRequest, upgradeResponse, callback) -> new EchoEndpoint());
        }));
        server.start();
        serverPort = connector.getLocalPort();

        recording = tempDir.resolve("recording.xml").toFile();
        ProxyConfiguration config = mock(ProxyConfiguration.class);
        when(config.getOutputFile()).thenReturn(recording.getPath());
        when(config.getInclusions()).thenReturn(Collections.emptySet());
        when(config.getExclusions()).thenReturn(Collections.emptySet());
        when(config.getBodyInclusions()).thenReturn(Collections.emptySet());
        when(config.getBodyExclusions()).thenReturn(Collections.emptySet());
        application = new Application(config);

        // the same chain ProxyApp.start() builds
        proxyPort = freePort();
        InetSocketAddress listen = new InetSocketAddress("localhost", proxyPort);
        final ProxySelector direct = Main.getProxySelector("DIRECT");
        DefaultHttpRequestHandler drh = new DefaultHttpRequestHandler() {
            @Override
            protected org.owasp.proxy.http.client.HttpClient createClient() {
                org.owasp.proxy.http.client.HttpClient client = super.createClient();
                client.setProxySelector(direct);
                client.setSoTimeout(0);
                return client;
            }
        };
        ServerGroup sg = new ServerGroup();
        sg.addServer(listen);
        drh.setServerGroup(sg);
        BufferedMessageInterceptor bmi = new BufferedMessageInterceptor() {
            @Override
            public Action directResponse(RequestHeader request, MutableResponseHeader response) {
                return Action.BUFFER;
            }

            @Override
            public Action directRequest(MutableRequestHeader request) {
                return Action.BUFFER;
            }
        };
        HttpRequestHandler rh = new BufferingHttpRequestHandler(drh, bmi, 4 * 1024 * 1024, application);
        HttpProxyConnectionHandler hpch = new HttpProxyConnectionHandler(rh);
        TargetedConnectionHandler tch = new SSLConnectionHandler(
                new AutoGeneratingContextSelector(new X500Principal("cn=Test CA,o=Tank")), true, hpch);
        tch = new LoopAvoidingTargetedConnectionHandler(sg, tch);
        hpch.setConnectHandler(tch);
        application.startSession(new TransactionRecordedListener() {
            @Override
            public void transactionProcessed(Transaction t, boolean filtered) {
                recorded.add(t);
            }

            @Override
            public void webSocketMessageRecorded(WebSocketMessage message) {
                recorded.add(message);
            }
        });
        proxy = new Proxy(listen, new SocksConnectionHandler(tch, true), null);
        proxy.setSocketTimeout(0);
        proxy.start();
    }

    @AfterEach
    public void stop() throws Exception {
        if (proxy != null) {
            proxy.stop();
        }
        server.stop();
    }

    /** A client that goes through the proxy and queues what it receives. */
    private static class QueueingListener implements WebSocket.Listener {
        final LinkedBlockingQueue<Object> received = new LinkedBlockingQueue<>();
        private final StringBuilder text = new StringBuilder();
        private final java.io.ByteArrayOutputStream binary = new java.io.ByteArrayOutputStream();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                received.add(text.toString());
                text.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            binary.writeBytes(bytes);
            if (last) {
                received.add(binary.toByteArray());
                binary.reset();
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            received.add("closed:" + statusCode);
            return null;
        }
    }

    private void awaitRecorded(java.util.function.Predicate<Object> what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (recorded.stream().noneMatch(what)) {
            assertTrue(System.nanoTime() < deadline, "timed out waiting for the recording; have " + recorded);
            Thread.sleep(20);
        }
    }

    private static List<WebSocketMessage> messages(List<Object> entries, Direction direction) {
        return entries.stream().filter(WebSocketMessage.class::isInstance).map(WebSocketMessage.class::cast)
                .filter(m -> m.getDirection() == direction).collect(Collectors.toList());
    }

    @Test
    public void aWebSocketConversationWorksThroughTheProxyAndIsRecorded() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .proxy(ProxySelector.of(new InetSocketAddress("localhost", proxyPort))).build();

        // an ordinary request first: the proxy must still handle plain HTTP on its normal path
        HttpResponse<String> plain = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + "/plain")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, plain.statusCode());

        QueueingListener listener = new QueueingListener();
        WebSocket webSocket = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/echo"), listener)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        webSocket.sendText("hello", true).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals("echo:hello", listener.received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));

        byte[] bytes = new byte[70_000];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        webSocket.sendBinary(ByteBuffer.wrap(bytes), true).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertArrayEquals(bytes, (byte[]) listener.received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));

        webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals("closed:1000", listener.received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));

        awaitRecorded(entry -> entry instanceof WebSocketMessage
                && ((WebSocketMessage) entry).getType() == Type.close
                && ((WebSocketMessage) entry).getDirection() == Direction.server);
        proxy.stop();
        proxy = null;
        application.endSession();

        List<Object> entries;
        try (FileReader reader = new FileReader(recording)) {
            entries = new WebConversationJaxbParseXML().parseAll(reader);
        }
        List<Transaction> transactions = new ArrayList<>();
        entries.stream().filter(Transaction.class::isInstance).forEach(e -> transactions.add((Transaction) e));
        assertEquals(2, transactions.size());
        assertNull(transactions.get(0).getConnectionId());
        assertEquals(404, new HeaderParser(transactions.get(0).getResponse()).getStatusCode());

        Transaction handshake = transactions.get(1);
        assertNotNull(handshake.getConnectionId());
        assertEquals(101, new HeaderParser(handshake.getResponse()).getStatusCode());
        assertTrue(handshake.getRequest().getFirstLine().contains("/echo"));
        // the handshake comes before any of the connection's messages
        assertTrue(entries.indexOf(handshake) < entries.indexOf(messages(entries, Direction.client).get(0)));

        List<WebSocketMessage> fromClient = messages(entries, Direction.client);
        assertEquals(List.of(Type.text, Type.binary, Type.close),
                fromClient.stream().map(WebSocketMessage::getType).collect(Collectors.toList()));
        assertEquals("hello", fromClient.get(0).getBodyAsString());
        assertArrayEquals(bytes, fromClient.get(1).getBody());
        assertEquals(1000, fromClient.get(2).getCloseCode());

        List<WebSocketMessage> fromServer = messages(entries, Direction.server);
        assertEquals(List.of(Type.text, Type.binary, Type.close),
                fromServer.stream().map(WebSocketMessage::getType).collect(Collectors.toList()));
        assertEquals("echo:hello", fromServer.get(0).getBodyAsString());
        assertArrayEquals(bytes, fromServer.get(1).getBody());

        for (WebSocketMessage message : messages(entries, Direction.client)) {
            assertEquals(handshake.getConnectionId(), message.getConnectionId());
            assertTrue(message.getTimestamp() > 0);
        }
    }
}
