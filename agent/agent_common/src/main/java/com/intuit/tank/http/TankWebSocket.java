package com.intuit.tank.http;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * An open WebSocket connection belonging to one virtual user. Calls are made from that user's thread, one at a time.
 */
public interface TankWebSocket {

    /** A complete message from the server, with fragments already joined. */
    record Message(boolean binary, byte[] data) {
        public String text() {
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    /**
     * @throws IOException
     *             if the connection is closed or the message could not be written within the timeout
     */
    void sendText(String text, long timeoutMs) throws IOException;

    /**
     * @throws IOException
     *             if the connection is closed or the message could not be written within the timeout
     */
    void sendBinary(byte[] data, long timeoutMs) throws IOException;

    /**
     * Takes the oldest received message that matches. Messages that do not match stay buffered for a later call, so a
     * server that sends in a different order, or sends extra messages, does not break the wait.
     *
     * @param contains
     *            text the message must contain, or null/empty to take the next message
     * @return the message, or null if none matched before the timeout or the connection closed
     */
    Message awaitMessage(String contains, long timeoutMs) throws InterruptedException;

    /**
     * Sends a close frame and waits for the server to close its side.
     *
     * @return true if the connection closed cleanly within the timeout
     */
    boolean close(int statusCode, long timeoutMs);

    /** Drops the connection without a close handshake. Safe to call more than once. */
    void abort();

    boolean isOpen();
}
