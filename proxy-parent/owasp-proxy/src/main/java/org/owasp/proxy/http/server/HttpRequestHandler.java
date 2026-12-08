/*
 * This file is part of the OWASP Proxy, a free intercepting proxy library.
 * Copyright (C) 2008-2010 Rogan Dawes <rogan@dawes.za.net>
 * 
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 * 
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 * 
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to:
 * The Free Software Foundation, Inc., 
 * 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 *
 */

package org.owasp.proxy.http.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;

import org.owasp.proxy.http.MessageFormatException;
import org.owasp.proxy.http.StreamingRequest;
import org.owasp.proxy.http.StreamingResponse;

public interface HttpRequestHandler {

    StreamingResponse handleRequest(InetAddress source, StreamingRequest request, boolean isContinue)
            throws IOException, MessageFormatException;

    void dispose() throws IOException;

    /**
     * The two byte streams of the connection to the server, once it has stopped speaking HTTP.
     *
     * @param fromServer
     *            bytes the server sends
     * @param toServer
     *            where to write bytes for the server
     */
    final class UpgradedConnection {
        private final InputStream fromServer;
        private final OutputStream toServer;

        public UpgradedConnection(InputStream fromServer, OutputStream toServer) {
            this.fromServer = fromServer;
            this.toServer = toServer;
        }

        public InputStream fromServer() {
            return fromServer;
        }

        public OutputStream toServer() {
            return toServer;
        }
    }

    /**
     * Called on the connection's thread straight after {@link #handleRequest} returned a
     * <code>101 Switching Protocols</code> response to a WebSocket upgrade. From here on the connection carries
     * WebSocket frames, not HTTP, so the proxy relays bytes both ways until either side closes.
     * <p>
     * A handler that sits in front of another one passes the call on, and may wrap the streams to watch the traffic.
     *
     * @return the streams of the server connection, or null if this handler cannot hand its connection over, in
     *         which case the 101 response is treated like any other response
     */
    default UpgradedConnection upgrade(StreamingRequest request, StreamingResponse response) throws IOException {
        return null;
    }

}
