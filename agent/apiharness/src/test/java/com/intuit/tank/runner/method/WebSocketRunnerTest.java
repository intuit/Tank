package com.intuit.tank.runner.method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.data.AssignmentData;
import com.intuit.tank.harness.data.HDRequest;
import com.intuit.tank.harness.data.HDResponse;
import com.intuit.tank.harness.data.HDTestPlan;
import com.intuit.tank.harness.data.Header;
import com.intuit.tank.harness.data.ValidationData;
import com.intuit.tank.harness.data.WebSocketStep;
import com.intuit.tank.harness.test.MockFlowController;
import com.intuit.tank.harness.test.data.Variables;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.TankWebSocket;
import com.intuit.tank.http.TankWebSocketClient;
import com.intuit.tank.runner.TestHttpClient;
import com.intuit.tank.runner.TestPlanRunner;
import com.intuit.tank.runner.TestStepContext;
import com.intuit.tank.script.ScriptConstants;

public class WebSocketRunnerTest {

    /** A connection that records what was sent and hands back queued server messages. */
    private static class FakeSocket implements TankWebSocket {
        final List<String> sentText = new ArrayList<>();
        final List<byte[]> sentBinary = new ArrayList<>();
        final Deque<Message> incoming = new ArrayDeque<>();
        boolean open = true;
        boolean aborted;
        int closeCode = -1;
        String lastMatch;

        @Override
        public void sendText(String text, long timeoutMs) throws IOException {
            if (!open) {
                throw new IOException("closed");
            }
            sentText.add(text);
        }

        @Override
        public void sendBinary(byte[] data, long timeoutMs) {
            sentBinary.add(data);
        }

        @Override
        public Message awaitMessage(String contains, long timeoutMs) {
            lastMatch = contains;
            return incoming.pollFirst();
        }

        @Override
        public boolean close(int statusCode, long timeoutMs) {
            closeCode = statusCode;
            open = false;
            return true;
        }

        @Override
        public void abort() {
            aborted = true;
            open = false;
        }

        @Override
        public boolean isOpen() {
            return open;
        }
    }

    /** A client that can open WebSockets, handing out the sockets queued for it. */
    private static class FakeWebSocketClient extends TestHttpClient implements TankWebSocketClient {
        final Deque<FakeSocket> toOpen = new ArrayDeque<>();
        BaseRequest handshake;
        int refuseWith = -1;

        @Override
        public TankWebSocket openWebSocket(BaseRequest request, long timeoutMs) {
            handshake = request;
            request.buildWebSocketUri();
            if (refuseWith != -1) {
                request.getResponse().setHttpCode(refuseWith);
                return null;
            }
            request.getResponse().setHttpCode(101);
            return toOpen.pollFirst();
        }
    }

    private Variables variables;
    private TestPlanRunner testPlanRunner;
    private FakeWebSocketClient client;

    @BeforeEach
    public void init() {
        variables = new Variables();
        variables.addVariable("THREAD_ID", "1");
        variables.addVariable("room", "42");
        testPlanRunner = new TestPlanRunner(new HDTestPlan(), 1, "com.intuit.tank.runner.TestHttpClient");
        client = new FakeWebSocketClient();

        APITestHarness instance = APITestHarness.getInstance();
        instance.setFlowControllerTemplate(new MockFlowController());
        instance.runConcurrentTestPlans();
    }

    @AfterEach
    public void cleanup() {
        APITestHarness.destroyCurrentInstance();
    }

    private WebSocketStep step(String action) {
        WebSocketStep step = new WebSocketStep();
        step.setAction(action);
        step.setConnection("chat");
        step.setOnFail("abort");
        HDRequest request = new HDRequest();
        request.setQueryString(new ArrayList<>());
        request.setRequestHeaders(new ArrayList<>());
        step.setRequest(request);
        step.setResponse(new HDResponse());
        return step;
    }

    private TestStepContext run(WebSocketStep step) {
        TestStepContext tsc = new TestStepContext(step, variables, "plan", "unique", new TimerMap(), testPlanRunner);
        tsc.setHttpClient(client);
        tsc.setResult(RunnerFactory.getRunner(tsc).execute());
        return tsc;
    }

    private FakeSocket connect() {
        FakeSocket socket = new FakeSocket();
        client.toOpen.add(socket);
        WebSocketStep connect = step(ScriptConstants.WS_ACTION_CONNECT);
        connect.getRequest().setProtocol("wss");
        connect.getRequest().setHost("example.com");
        connect.getRequest().setPath("/socket");
        assertEquals("PASS", run(connect).getResult());
        return socket;
    }

    private static TankWebSocket.Message text(String text) {
        return new TankWebSocket.Message(false, text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void factoryGivesWebSocketStepsTheWebSocketRunner() {
        TestStepContext tsc = new TestStepContext(step(ScriptConstants.WS_ACTION_CLOSE), variables, "", "",
                new TimerMap(), testPlanRunner);
        assertEquals(WebSocketRunner.class, RunnerFactory.getRunner(tsc).getClass());
    }

    @Test
    public void connectResolvesVariablesAndKeepsTheSocketForTheUser() {
        FakeSocket socket = new FakeSocket();
        client.toOpen.add(socket);
        WebSocketStep connect = step(ScriptConstants.WS_ACTION_CONNECT);
        connect.getRequest().setProtocol("wss");
        connect.getRequest().setHost("example.com");
        connect.getRequest().setPort("8443");
        connect.getRequest().setPath("/rooms/#{room}");
        Header query = new Header();
        query.setKey("room");
        query.setValue("@room");
        connect.getRequest().getQueryString().add(query);
        Header header = new Header();
        header.setKey("X-Room");
        header.setValue("#{room}");
        connect.getRequest().getRequestHeaders().add(header);

        TestStepContext tsc = run(connect);

        assertEquals("PASS", tsc.getResult());
        assertEquals("wss://example.com:8443/rooms/42?room=42", client.handshake.getRequestUrl());
        assertEquals("42", client.handshake.getHeaderInformation().get("x-room"));
        assertEquals(101, tsc.getResponse().getHttpCode());
        assertSame(socket, testPlanRunner.getWebSockets().get("chat"));
    }

    @Test
    public void connectFailsWhenTheServerRefusesTheUpgrade() {
        client.refuseWith = 403;
        WebSocketStep connect = step(ScriptConstants.WS_ACTION_CONNECT);
        connect.getRequest().setHost("example.com");

        TestStepContext tsc = run(connect);

        assertEquals("FAIL", tsc.getResult());
        assertEquals(403, tsc.getResponse().getHttpCode());
        assertTrue(testPlanRunner.getWebSockets().isEmpty());
    }

    @Test
    public void connectFailsOnAClientThatCannotOpenWebSockets() {
        WebSocketStep connect = step(ScriptConstants.WS_ACTION_CONNECT);
        connect.getRequest().setHost("example.com");
        TestStepContext tsc = new TestStepContext(connect, variables, "plan", "unique", new TimerMap(),
                testPlanRunner);
        tsc.setHttpClient(new TestHttpClient());

        assertEquals("FAIL", RunnerFactory.getRunner(tsc).execute());
        assertEquals(-1, tsc.getResponse().getHttpCode());
    }

    @Test
    public void reconnectingUnderTheSameNameDropsTheEarlierSocket() {
        FakeSocket first = connect();
        FakeSocket second = connect();

        assertTrue(first.aborted);
        assertSame(second, testPlanRunner.getWebSockets().get("chat"));
    }

    @Test
    public void sendWritesTheEvaluatedPayload() {
        FakeSocket socket = connect();
        WebSocketStep send = step(ScriptConstants.WS_ACTION_SEND);
        send.getRequest().setPayload("{\"join\":\"#{room}\"}");

        TestStepContext tsc = run(send);

        assertEquals("PASS", tsc.getResult());
        assertEquals(List.of("{\"join\":\"42\"}"), socket.sentText);
        assertEquals(200, tsc.getResponse().getHttpCode());
    }

    @Test
    public void binarySendDecodesTheBase64Payload() {
        FakeSocket socket = connect();
        WebSocketStep send = step(ScriptConstants.WS_ACTION_SEND);
        send.setBinary(true);
        send.getRequest().setPayload("AAEC");

        assertEquals("PASS", run(send).getResult());
        assertEquals(1, socket.sentBinary.size());
        assertEquals(3, socket.sentBinary.get(0).length);
    }

    @Test
    public void sendFailsWithoutAnOpenConnection() {
        WebSocketStep send = step(ScriptConstants.WS_ACTION_SEND);
        send.getRequest().setPayload("hello");
        assertEquals("FAIL", run(send).getResult());

        FakeSocket socket = connect();
        socket.open = false;
        TestStepContext tsc = run(send);
        assertEquals("FAIL", tsc.getResult());
        assertEquals(-1, tsc.getResponse().getHttpCode());
    }

    @Test
    public void expectValidatesAndAssignsFromTheReceivedMessage() {
        FakeSocket socket = connect();
        socket.incoming.add(text("{\"status\":\"ok\",\"id\":\"s-7\"}"));
        WebSocketStep expect = step(ScriptConstants.WS_ACTION_EXPECT);
        expect.setMatch("#{room}");
        ValidationData validation = new ValidationData();
        validation.setKey("/status");
        validation.setCondition("==");
        validation.setValue("ok");
        expect.getResponse().getValidation().getBodyValidation().add(validation);
        AssignmentData assignment = new AssignmentData();
        assignment.setKey("sessionId");
        assignment.setValue("/id");
        expect.getResponse().getAssignment().getBodyVariable().add(assignment);

        TestStepContext tsc = run(expect);

        assertEquals("PASS", tsc.getResult());
        assertEquals("42", socket.lastMatch);
        assertEquals(200, tsc.getResponse().getHttpCode());
        assertEquals("{\"status\":\"ok\",\"id\":\"s-7\"}", tsc.getResponse().getResponseBody());
        assertEquals("s-7", variables.getVariable("sessionId"));
    }

    @Test
    public void expectFailsWhenAValidationDoesNotHold() {
        FakeSocket socket = connect();
        socket.incoming.add(text("{\"status\":\"error\"}"));
        WebSocketStep expect = step(ScriptConstants.WS_ACTION_EXPECT);
        ValidationData validation = new ValidationData();
        validation.setKey("/status");
        validation.setCondition("==");
        validation.setValue("ok");
        expect.getResponse().getValidation().getBodyValidation().add(validation);

        TestStepContext tsc = run(expect);

        assertEquals("FAIL", tsc.getResult());
        assertFalse(tsc.getErrors().isEmpty());
    }

    @Test
    public void expectTimesOutWith408AndFailsWithMinusOneWhenTheServerClosed() {
        FakeSocket socket = connect();
        WebSocketStep expect = step(ScriptConstants.WS_ACTION_EXPECT);

        TestStepContext timedOut = run(expect);
        assertEquals("FAIL", timedOut.getResult());
        assertEquals(408, timedOut.getResponse().getHttpCode());

        socket.open = false;
        TestStepContext closed = run(expect);
        assertEquals("FAIL", closed.getResult());
        assertEquals(-1, closed.getResponse().getHttpCode());
    }

    @Test
    public void closeSendsTheCloseCodeAndForgetsTheConnection() {
        FakeSocket socket = connect();
        WebSocketStep close = step(ScriptConstants.WS_ACTION_CLOSE);
        close.setCloseCode("1001");

        TestStepContext tsc = run(close);

        assertEquals("PASS", tsc.getResult());
        assertEquals(1001, socket.closeCode);
        assertNull(testPlanRunner.getWebSockets().get("chat"));
        assertEquals("FAIL", run(close).getResult());
    }
}
