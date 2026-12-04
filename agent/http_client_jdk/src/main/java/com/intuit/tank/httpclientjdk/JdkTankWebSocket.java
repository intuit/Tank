package com.intuit.tank.httpclientjdk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import com.intuit.tank.http.TankWebSocket;

/**
 * A virtual user's WebSocket on the JDK client. The listener joins fragments into whole messages and buffers them
 * until a step asks for one.
 * <p>
 * The buffer is bounded: a script that only sends never reads it, and a chatty server would otherwise grow it for the
 * whole test. When it is full the oldest message is dropped.
 */
class JdkTankWebSocket implements TankWebSocket, WebSocket.Listener {

    static final int MAX_BUFFERED_MESSAGES = Integer.getInteger("tank.http.jdk.websocket.buffer.size", 256);

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Message> messages = new ArrayDeque<>();
    private final StringBuilder textParts = new StringBuilder();
    private final ByteArrayOutputStream binaryParts = new ByteArrayOutputStream();

    private volatile WebSocket webSocket;
    private volatile boolean closed;

    /** Called once the handshake has completed. */
    void attach(WebSocket webSocket) {
        this.webSocket = webSocket;
    }

    @Override
    public void sendText(String text, long timeoutMs) throws IOException {
        send(requireOpen().sendText(text, true), timeoutMs);
    }

    @Override
    public void sendBinary(byte[] data, long timeoutMs) throws IOException {
        send(requireOpen().sendBinary(ByteBuffer.wrap(data), true), timeoutMs);
    }

    private WebSocket requireOpen() throws IOException {
        WebSocket ws = webSocket;
        if (ws == null || closed || ws.isOutputClosed()) {
            throw new IOException("WebSocket is closed");
        }
        return ws;
    }

    private static void send(CompletableFuture<WebSocket> sent, long timeoutMs) throws IOException {
        try {
            sent.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IOException("WebSocket send failed: " + e.getCause(), e.getCause());
        } catch (TimeoutException e) {
            throw new IOException("WebSocket send timed out after " + timeoutMs + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while sending on WebSocket");
        }
    }

    @Override
    public Message awaitMessage(String contains, long timeoutMs) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        lock.lock();
        try {
            while (true) {
                Message match = takeMatch(contains);
                if (match != null) {
                    return match;
                }
                if (closed || remaining <= 0) {
                    return null;
                }
                remaining = changed.awaitNanos(remaining);
            }
        } finally {
            lock.unlock();
        }
    }

    private Message takeMatch(String contains) {
        for (Iterator<Message> it = messages.iterator(); it.hasNext();) {
            Message message = it.next();
            if (contains == null || contains.isEmpty() || (!message.binary() && message.text().contains(contains))) {
                it.remove();
                return message;
            }
        }
        return null;
    }

    @Override
    public boolean close(int statusCode, long timeoutMs) {
        WebSocket ws = webSocket;
        if (ws == null) {
            return false;
        }
        boolean clean = false;
        try {
            if (!ws.isOutputClosed()) {
                ws.sendClose(statusCode, "").get(timeoutMs, TimeUnit.MILLISECONDS);
            }
            clean = awaitClosed(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // fall through to abort
        }
        if (!clean) {
            abort();
        }
        return clean;
    }

    private boolean awaitClosed(long timeoutMs) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        lock.lock();
        try {
            while (!closed && remaining > 0) {
                remaining = changed.awaitNanos(remaining);
            }
            return closed;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void abort() {
        WebSocket ws = webSocket;
        if (ws != null) {
            ws.abort();
        }
        markClosed();
    }

    @Override
    public boolean isOpen() {
        return webSocket != null && !closed;
    }

    private void markClosed() {
        lock.lock();
        try {
            closed = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void deliver(Message message) {
        lock.lock();
        try {
            if (messages.size() >= MAX_BUFFERED_MESSAGES) {
                messages.pollFirst();
            }
            messages.addLast(message);
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    // ---- WebSocket.Listener: invoked one call at a time by the JDK client ----

    @Override
    public void onOpen(WebSocket webSocket) {
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        textParts.append(data);
        if (last) {
            deliver(new Message(false, textParts.toString().getBytes(StandardCharsets.UTF_8)));
            textParts.setLength(0);
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
        byte[] part = new byte[data.remaining()];
        data.get(part);
        binaryParts.writeBytes(part);
        if (last) {
            deliver(new Message(true, binaryParts.toByteArray()));
            binaryParts.reset();
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        markClosed();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        markClosed();
    }
}
