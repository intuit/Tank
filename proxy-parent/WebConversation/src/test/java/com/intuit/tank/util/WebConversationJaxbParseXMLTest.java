package com.intuit.tank.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import jakarta.xml.bind.JAXBContext;

import org.junit.jupiter.api.Test;

import com.intuit.tank.conversation.Protocol;
import com.intuit.tank.conversation.Request;
import com.intuit.tank.conversation.Response;
import com.intuit.tank.conversation.Session;
import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.conversation.WebSocketMessage;
import com.intuit.tank.conversation.WebSocketMessage.Direction;
import com.intuit.tank.conversation.WebSocketMessage.Type;

public class WebConversationJaxbParseXMLTest {

    private static Transaction transaction(String path, String connectionId) {
        Request request = new Request();
        request.setProtocol(Protocol.https);
        request.setFirstLine("GET " + path + " HTTP/1.1");
        Response response = new Response();
        response.setFirstLine("HTTP/1.1 200 OK");
        Transaction transaction = new Transaction();
        transaction.setRequest(request);
        transaction.setResponse(response);
        transaction.setConnectionId(connectionId);
        return transaction;
    }

    @Test
    public void webSocketMessagesKeepTheirPlaceAmongTransactions() throws Exception {
        WebSocketMessage sent = new WebSocketMessage("c1", Direction.client, Type.text,
                "hello".getBytes(StandardCharsets.UTF_8), 1000L);
        WebSocketMessage received = new WebSocketMessage("c1", Direction.server, Type.binary,
                new byte[] { 0, 1, (byte) 0xff }, 1250L);
        WebSocketMessage close = new WebSocketMessage("c1", Direction.client, Type.close, null, 1300L);
        close.setCloseCode(1000);
        Session session = Session.ofEntries(
                List.of(transaction("/page", null), transaction("/socket", "c1"), sent, transaction("/api", null),
                        received, close),
                true);
        StringWriter xml = new StringWriter();
        JAXBContext.newInstance(Session.class.getPackage().getName()).createMarshaller().marshal(session, xml);

        List<Object> entries = new WebConversationJaxbParseXML().parseAll(new StringReader(xml.toString()));

        assertEquals(6, entries.size());
        assertNull(((Transaction) entries.get(0)).getConnectionId());
        assertEquals("c1", ((Transaction) entries.get(1)).getConnectionId());
        WebSocketMessage parsedSent = assertInstanceOf(WebSocketMessage.class, entries.get(2));
        assertEquals(Direction.client, parsedSent.getDirection());
        assertEquals(Type.text, parsedSent.getType());
        assertEquals("hello", parsedSent.getBodyAsString());
        assertEquals(1000L, parsedSent.getTimestamp());
        assertInstanceOf(Transaction.class, entries.get(3));
        assertArrayEquals(new byte[] { 0, 1, (byte) 0xff }, ((WebSocketMessage) entries.get(4)).getBody());
        assertEquals(1000, ((WebSocketMessage) entries.get(5)).getCloseCode());

        // callers that only know transactions still get just those
        assertEquals(3, new WebConversationJaxbParseXML().parse(xml.toString()).size());
        assertEquals(3, session.getTransactions().size());
    }
}
