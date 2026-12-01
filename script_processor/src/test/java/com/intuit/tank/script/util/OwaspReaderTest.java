package com.intuit.tank.script.util;

/*
 * #%L
 * Script Processor
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.util.Collection;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

import org.json.JSONException;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.project.RequestData;
import com.intuit.tank.project.ScriptStep;
import com.intuit.tank.vm.exception.WatsParseException;

/**
 * The class <code>OwaspReaderTest</code> contains tests for the class <code>{@link OwaspReader}</code>.
 *
 * @generatedBy CodePro at 12/16/14 4:48 PM
 */
public class OwaspReaderTest {
    /**
     * Run the OwaspReader() constructor test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test
    public void testOwaspReader_1()
        throws Exception {

        OwaspReader result = new OwaspReader();

        assertNotNull(result);
    }

    /**
     * Run the Set<RequestData> rawJsonToSet(String) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test()
    public void testRawJsonToSet_1()
        throws Exception {
        String response = "";

        assertThrows(org.json.JSONException.class, () -> OwaspReader.rawJsonToSet(response));
    }

    /**
     * Run the Set<RequestData> rawJsonToSet(String) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test()
    public void testRawJsonToSet_2()
        throws Exception {
        String response = "";

        assertThrows(org.json.JSONException.class, () -> OwaspReader.rawJsonToSet(response));
    }

    /**
     * Run the Set<RequestData> rawJsonToSet(String) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test()
    public void testRawJsonToSet_3()
        throws Exception {
        String response = "";

        assertThrows(org.json.JSONException.class, () ->  OwaspReader.rawJsonToSet(response));
    }

 

    /**
     * Run the List<ScriptStep> read(String) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test()
    public void testRead_4()
        throws Exception {
        OwaspReader fixture = new OwaspReader();
        String xml = "";

        assertThrows(com.intuit.tank.vm.exception.WatsParseException.class, () -> fixture.read(xml));
    }

    /**
     * Run the List<ScriptStep> transactionsToRequest(Collection<Transaction>) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test
    public void testTransactionsToRequest_1()
        throws Exception {
        OwaspReader fixture = new OwaspReader();
        Collection<Transaction> entries = new LinkedList();

        List<ScriptStep> result = fixture.transactionsToRequest(entries);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    /**
     * Run the List<ScriptStep> transactionsToRequest(Collection<Transaction>) method test.
     *
     * @throws Exception
     *
     * @generatedBy CodePro at 12/16/14 4:48 PM
     */
    @Test
    public void testTransactionsToRequest_2()
        throws Exception {
        OwaspReader fixture = new OwaspReader();
        Collection<Transaction> entries = new LinkedList();

        List<ScriptStep> result = fixture.transactionsToRequest(entries);

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    private static Transaction transaction(String firstLine, String host, String status, String connectionId) {
        com.intuit.tank.conversation.Request request = new com.intuit.tank.conversation.Request();
        request.setProtocol(com.intuit.tank.conversation.Protocol.http);
        request.setFirstLine(firstLine);
        request.addHeader("Host", host);
        com.intuit.tank.conversation.Response response = new com.intuit.tank.conversation.Response();
        response.setFirstLine("HTTP/1.1 " + status);
        Transaction transaction = new Transaction();
        transaction.setRequest(request);
        transaction.setResponse(response);
        transaction.setConnectionId(connectionId);
        return transaction;
    }

    private static com.intuit.tank.conversation.WebSocketMessage message(String connectionId, boolean fromClient,
            com.intuit.tank.conversation.WebSocketMessage.Type type, String body, long timestamp) {
        return new com.intuit.tank.conversation.WebSocketMessage(connectionId,
                fromClient ? com.intuit.tank.conversation.WebSocketMessage.Direction.client
                        : com.intuit.tank.conversation.WebSocketMessage.Direction.server,
                type, body == null ? null : body.getBytes(java.nio.charset.StandardCharsets.UTF_8), timestamp);
    }

    private static String data(ScriptStep step, String key) {
        return step.getData().stream().filter(d -> key.equals(d.getKey())).map(RequestData::getValue).findFirst()
                .orElse(null);
    }

    /** What the proxy records: both ends send a close frame, and two sockets may be open at once. */
    @Test
    public void proxyRecordingWithTwoSocketsAndCloseFrames() {
        com.intuit.tank.conversation.WebSocketMessage.Type text = com.intuit.tank.conversation.WebSocketMessage.Type.text;
        com.intuit.tank.conversation.WebSocketMessage.Type close = com.intuit.tank.conversation.WebSocketMessage.Type.close;
        com.intuit.tank.conversation.WebSocketMessage clientClose = message("a", true, close, null, 1300);
        clientClose.setCloseCode(1001);
        List<Object> recording = List.of(
                transaction("GET /chat HTTP/1.1", "localhost:9000", "101 Switching Protocols", "a"),
                transaction("GET /feed HTTP/1.1", "localhost:9000", "101 Switching Protocols", "b"),
                message("a", true, text, "hi", 1000),
                message("b", false, text, "tick", 1100),
                // a message on a connection whose handshake was filtered out of the recording
                message("gone", true, text, "ignored", 1200),
                clientClose,
                message("a", false, close, null, 1310),
                message("a", true, text, "after close", 1400));

        List<ScriptStep> steps = new OwaspReader().recordingToSteps(recording);

        assertEquals(List.of("connect/ws1", "connect/ws2", "send/ws1", "expect/ws2", "close/ws1", "close/ws2"),
                steps.stream().map(s -> data(s, "ws-action") + "/" + data(s, "ws-connection")).toList());
        assertEquals("ws", steps.get(0).getProtocol());
        assertEquals("localhost:9000", steps.get(0).getHostname());
        assertEquals("1001", data(steps.get(4), "ws-close-code"));
        // the socket the recording left open is closed at the end
        assertNull(data(steps.get(5), "ws-close-code"));
    }
}
