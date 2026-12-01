package com.intuit.tank.http;

/**
 * Implemented by a {@link TankHttpClient} that can also open WebSocket connections. Clients that do not implement it
 * cannot run WebSocket steps.
 */
public interface TankWebSocketClient {

    /**
     * Opens a WebSocket to the URL the request describes, sending its headers and the user's cookies with the
     * handshake.
     * <p>
     * The request's response is filled in either way: status 101 and the handshake time on success; the server's
     * status and headers if it refused the upgrade; status left at -1 if the connection could not be made.
     *
     * @return the open connection, or null if the handshake failed
     */
    TankWebSocket openWebSocket(BaseRequest request, long timeoutMs);
}
