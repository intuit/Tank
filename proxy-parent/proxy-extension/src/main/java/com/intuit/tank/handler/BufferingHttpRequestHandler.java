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

package com.intuit.tank.handler;

/*
 * #%L
 * proxy-extension
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.InetAddress;

import jakarta.xml.bind.JAXBException;

import org.owasp.proxy.http.BufferedRequest;
import org.owasp.proxy.http.MessageFormatException;
import org.owasp.proxy.http.MessageUtils;
import org.owasp.proxy.http.MutableBufferedRequest;
import org.owasp.proxy.http.MutableBufferedResponse;
import org.owasp.proxy.http.NamedValue;
import org.owasp.proxy.http.RequestHeader;
import org.owasp.proxy.http.StreamingRequest;
import org.owasp.proxy.http.StreamingResponse;
import org.owasp.proxy.http.server.BufferedMessageInterceptor;
import org.owasp.proxy.http.server.BufferedMessageInterceptor.Action;
import org.owasp.proxy.http.server.HttpRequestHandler;
import org.owasp.proxy.io.CountingInputStream;
import org.owasp.proxy.io.SizeLimitExceededException;
import org.owasp.proxy.util.AsciiString;

import com.intuit.tank.conversation.Header;
import com.intuit.tank.conversation.Protocol;
import com.intuit.tank.conversation.Request;
import com.intuit.tank.conversation.Response;
import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.conversation.WebSocketMessage;
import com.intuit.tank.entity.Application;

public class BufferingHttpRequestHandler implements HttpRequestHandler {

    private static final byte[] CONTINUE = AsciiString
            .getBytes("HTTP/1.1 100 Continue\r\n\r\n");

    private final HttpRequestHandler next;

    protected int max = 0;

    private BufferedMessageInterceptor interceptor;

    private Application application;

    /**
     * The id of the WebSocket connection this thread's request has just opened and recorded, waiting for
     * {@link #upgrade} to pick it up. The handler is shared by all connections; each runs on its own thread.
     */
    private final ThreadLocal<String> recordedUpgrade = new ThreadLocal<String>();

    public BufferingHttpRequestHandler(final HttpRequestHandler next,
            BufferedMessageInterceptor interceptor, Application application) {
        this.next = next;
        this.application = application;
        this.interceptor = interceptor;
    }

    public BufferingHttpRequestHandler(final HttpRequestHandler next,
            BufferedMessageInterceptor interceptor, final int max, Application application) {
        this.next = next;
        this.interceptor = interceptor;
        this.max = max;
        this.application = application;
    }

    public void setMaximumContentSize(int max) {
        this.max = max;
    }

    /*
     * (non-Javadoc)
     * 
     * @see org.owasp.proxy.daemon.HttpRequestHandler#dispose()
     */
    public final void dispose() throws IOException {
        next.dispose();
    }

    private BufferedRequest handleRequest(StreamingRequest request)
            throws IOException, MessageFormatException {
        final Action action = interceptor.directRequest(request);
        final MutableBufferedRequest brq;
        if (Action.BUFFER.equals(action)) {
            brq = new MutableBufferedRequest.Impl();
            try {
                MessageUtils.buffer(request, brq, max);
                interceptor.processRequest(brq);
                MessageUtils.stream(brq, request);
            } catch (SizeLimitExceededException slee) {
                final InputStream buffered = new ByteArrayInputStream(brq
                        .getContent());
                InputStream content = request.getContent();
                content = new SequenceInputStream(buffered, content);
                content = new CountingInputStream(content) {
                    protected void eof() {
                        interceptor.requestContentSizeExceeded(brq, getCount());
                    }
                };
                request.setContent(content);
            }
        } else if (Action.STREAM.equals(action)) {
            brq = new MutableBufferedRequest.Impl();
            MessageUtils.delayedCopy(request, brq, max,
                    new MessageUtils.DelayedCopyObserver() {
                        @Override
                        public void copyCompleted(boolean overflow, int size) {
                            if (overflow) {
                                interceptor.requestContentSizeExceeded(brq,
                                        size);
                            } else {
                                interceptor.requestStreamed(brq);
                            }
                        }
                    });
        } else {
            brq = null;
        }

        storeRequest(brq);
        return brq;
    }

    private Transaction storeRequest(final BufferedRequest brq) throws MessageFormatException {
        Request request = new Request();
        request.setBody(brq.getDecodedContent());
        request.setFirstLine(brq.getStartLine());
        request.setProtocol(brq.isSsl() ? Protocol.https : Protocol.http);

        NamedValue[] headers = brq.getHeaders();
        for (NamedValue namedValue : headers) {
            request.getHeaders().add(new Header(namedValue.getName(), namedValue.getValue()));
        }

        return application.setRequestForCurrentTransaction(request);
    }

    private void handleResponse(final BufferedRequest request,
            final StreamingResponse response) throws IOException,
            MessageFormatException {
        Action action = interceptor.directResponse(request, response);
        final MutableBufferedResponse brs;
        Transaction transaction = storeRequest(request);

        if (Action.BUFFER.equals(action)) {
            brs = new MutableBufferedResponse.Impl();
            try {
                if (request.getMethod().equalsIgnoreCase("head")) {
                    brs.setContent(null);
                    brs.setDecodedContent(null);
                    brs.setHeader(response.getHeader());
                    // brs.setStartLine(response.getStartLine());
                } else {
                    MessageUtils.buffer(response, brs, max);
                }
                interceptor.processResponse(request, brs);

                storeResponse(transaction, brs);
                MessageUtils.stream(brs, response);
            } catch (SizeLimitExceededException slee) {
                InputStream buffered = new ByteArrayInputStream(brs
                        .getContent());
                InputStream content = response.getContent();
                content = new SequenceInputStream(buffered, content);
                content = new CountingInputStream(content) {
                    protected void eof() {
                        interceptor.responseContentSizeExceeded(request, brs,
                                getCount());
                    }
                };
                response.setContent(content);
            }
        } else if (Action.STREAM.equals(action)) {
            brs = new MutableBufferedResponse.Impl();
            MessageUtils.delayedCopy(response, brs, max,
                    new MessageUtils.DelayedCopyObserver() {
                        @Override
                        public void copyCompleted(boolean overflow, int size) {
                            if (overflow) {
                                interceptor.responseContentSizeExceeded(
                                        request, brs, size);
                            } else {
                                interceptor.responseStreamed(request, brs);
                            }
                        }

                    });
            storeResponse(transaction, brs);
        }

    }

    private void storeResponse(Transaction transaction, MutableBufferedResponse brs)
            throws MessageFormatException {

        Response response = new Response();
        response.setBody(brs.getDecodedContent());
        response.setFirstLine(brs.getStartLine());
        NamedValue[] headers = brs.getHeaders();
        for (NamedValue namedValue : headers) {
            response.getHeaders().add(new Header(namedValue.getName(), namedValue.getValue()));
        }
        try {
            if (transaction != null) {
                application.setResponseForCurrentTransaction(transaction, response);
            }
        } catch (JAXBException e) {
            // TODO Auto-generated catch block
            e.printStackTrace();
        }
    }

    /*
     * (non-Javadoc)
     * 
     * @see org.owasp.proxy.daemon.HttpRequestHandler#handleRequest(java.net.InetAddress ,
     * org.owasp.httpclient.StreamingRequest)
     */
    final public StreamingResponse handleRequest(final InetAddress source,
            final StreamingRequest request, boolean isContinue)
            throws IOException, MessageFormatException {
        if (!isContinue && isExpectContinue(request)) {
            return get100Continue();
        }

        recordedUpgrade.remove();
        if (isWebSocketUpgrade(request)) {
            // without this the two ends may agree to compress messages, and the recording could not read them
            request.deleteHeader("Sec-WebSocket-Extensions");
        }
        BufferedRequest brq = handleRequest(request);
        isContinue = false;

        StreamingResponse response = null;
        if (isExpectContinue(request)) {
            StreamingRequest cont = new StreamingRequest.Impl(request);
            response = next.handleRequest(source, cont, false);
            isContinue = isContinue(response);
            if (!isContinue) {
                return response;
            }
        }
        response = next.handleRequest(source, request, isContinue);
        if (isSwitchingToWebSocket(response)) {
            // the connection now carries WebSocket frames; there is no response body to wait for
            if (brq != null) {
                recordHandshake(brq, response);
            }
        } else if (brq != null) {
            handleResponse(brq, response);
        }
        return response;
    }

    private static boolean isWebSocketUpgrade(RequestHeader request) throws MessageFormatException {
        String upgrade = request.getHeader("Upgrade");
        return upgrade != null && upgrade.trim().equalsIgnoreCase("websocket");
    }

    private static boolean isSwitchingToWebSocket(StreamingResponse response) throws MessageFormatException {
        String upgrade = response.getHeader("Upgrade");
        return "101".equals(response.getStatus()) && upgrade != null
                && upgrade.trim().equalsIgnoreCase("websocket");
    }

    /**
     * Records the upgrade request and its 101 response as a transaction that opens a WebSocket connection. The
     * connection's messages are recorded only if this transaction was (it may be filtered out, or recording paused).
     */
    private void recordHandshake(BufferedRequest request, StreamingResponse streamingResponse)
            throws MessageFormatException {
        Transaction transaction = storeRequest(request);
        String connectionId = java.util.UUID.randomUUID().toString();
        transaction.setConnectionId(connectionId);

        Response response = new Response();
        response.setFirstLine(streamingResponse.getStartLine());
        for (NamedValue namedValue : streamingResponse.getHeaders()) {
            response.getHeaders().add(new Header(namedValue.getName(), namedValue.getValue()));
        }
        try {
            if (application.setResponseForCurrentTransaction(transaction, response)) {
                recordedUpgrade.set(connectionId);
            }
        } catch (JAXBException e) {
            e.printStackTrace();
        }
    }

    /**
     * Passes the upgraded connection on, watched in both directions so the messages are recorded.
     */
    @Override
    public UpgradedConnection upgrade(StreamingRequest request, StreamingResponse response) throws IOException {
        final String connectionId = recordedUpgrade.get();
        recordedUpgrade.remove();
        UpgradedConnection server = next.upgrade(request, response);
        if (server == null || connectionId == null) {
            return server;
        }
        int limit = max > 0 ? max : Integer.MAX_VALUE;
        WebSocketFrameTap fromClient = new WebSocketFrameTap(
                recorder(connectionId, WebSocketMessage.Direction.client), limit);
        WebSocketFrameTap fromServer = new WebSocketFrameTap(
                recorder(connectionId, WebSocketMessage.Direction.server), limit);
        return new UpgradedConnection(fromServer.watch(server.fromServer()), fromClient.watch(server.toServer()));
    }

    private WebSocketFrameTap.Listener recorder(final String connectionId,
            final WebSocketMessage.Direction direction) {
        return new WebSocketFrameTap.Listener() {
            @Override
            public void onMessage(boolean binary, byte[] payload) {
                record(new WebSocketMessage(connectionId, direction,
                        binary ? WebSocketMessage.Type.binary : WebSocketMessage.Type.text, payload,
                        System.currentTimeMillis()));
            }

            @Override
            public void onClose(Integer statusCode) {
                WebSocketMessage close = new WebSocketMessage(connectionId, direction, WebSocketMessage.Type.close,
                        null, System.currentTimeMillis());
                close.setCloseCode(statusCode);
                record(close);
            }

            private void record(WebSocketMessage message) {
                try {
                    application.webSocketMessageRecorded(message);
                } catch (JAXBException | RuntimeException e) {
                    // recording must never break the connection being recorded
                    e.printStackTrace();
                }
            }
        };
    }

    private boolean isExpectContinue(final RequestHeader request)
            throws MessageFormatException {
        return "100-continue".equalsIgnoreCase(request.getHeader("Expect"));
    }

    private boolean isContinue(StreamingResponse response)
            throws MessageFormatException {
        return "100".equals(response.getStatus());
    }

    private StreamingResponse get100Continue() {
        StreamingResponse response = new StreamingResponse.Impl();
        response.setHeader(CONTINUE);
        return response;
    }

}
