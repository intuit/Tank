package com.intuit.tank.runner.method;

/*
 * #%L
 * Intuit Tank Agent (apiharness)
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.io.IOException;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.data.HDRequest;
import com.intuit.tank.harness.data.Header;
import com.intuit.tank.harness.data.WebSocketStep;
import com.intuit.tank.harness.functions.FunctionHandler;
import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.harness.test.data.Variables;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.http.HttpRequestFactory;
import com.intuit.tank.http.HttpResponseFactory;
import com.intuit.tank.http.TankWebSocket;
import com.intuit.tank.http.TankWebSocketClient;
import com.intuit.tank.logging.LogEventType;
import com.intuit.tank.runner.TestStepContext;
import com.intuit.tank.script.ScriptConstants;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.vm.common.util.ValidationUtil;

/**
 * Runs one WebSocket action (connect, send, expect or close) on one of the virtual user's named connections.
 * <p>
 * Each action is reported like a request so it shows up in results under its logging key:
 * <ul>
 * <li>connect: handshake time, status 101, or the server's status if it refused the upgrade</li>
 * <li>send: time to write the message, status 200</li>
 * <li>expect: time waited for the matching message, status 200, or 408 if none arrived in time</li>
 * <li>close: time for the close handshake, status 200</li>
 * </ul>
 * A status of -1 means the connection was not there or failed.
 */
class WebSocketRunner implements Runner {

    private static final Logger LOG = LogManager.getLogger(WebSocketRunner.class);

    static final long DEFAULT_TIMEOUT_MS = 30_000;
    static final int STATUS_OK = 200;
    static final int STATUS_TIMEOUT = 408;
    private static final int NORMAL_CLOSURE = 1000;

    private final TestStepContext tsc;
    private final WebSocketStep step;
    private final Variables variables;
    private final Map<String, TankWebSocket> sockets;

    WebSocketRunner(TestStepContext context) {
        this.tsc = context;
        this.step = (WebSocketStep) context.getTestStep();
        this.variables = context.getVariables();
        this.sockets = context.getParent().getWebSockets();
    }

    @Override
    public String execute() {
        String connection = StringUtils.defaultIfBlank(resolve(step.getConnection()),
                ScriptConstants.WS_DEFAULT_CONNECTION);
        long timeoutMs = NumberUtils.toLong(resolve(step.getTimeout()), DEFAULT_TIMEOUT_MS);
        BaseRequest request = HttpRequestFactory.getHttpRequest(ScriptConstants.PLAIN_TEXT_TYPE, tsc.getHttpClient());
        BaseResponse response = newResponse(null);
        String action = StringUtils.defaultString(step.getAction());

        String result = TankConstants.HTTP_CASE_FAIL;
        try {
            switch (action) {
                case ScriptConstants.WS_ACTION_CONNECT:
                    result = connect(connection, timeoutMs, request, response);
                    break;
                case ScriptConstants.WS_ACTION_SEND:
                    result = send(connection, timeoutMs, request, response);
                    break;
                case ScriptConstants.WS_ACTION_EXPECT:
                    response = expect(connection, timeoutMs, request, response);
                    result = response.getHttpCode() == STATUS_OK ? TankConstants.HTTP_CASE_PASS
                            : TankConstants.HTTP_CASE_FAIL;
                    break;
                case ScriptConstants.WS_ACTION_CLOSE:
                    result = close(connection, timeoutMs, request, response);
                    break;
                default:
                    LOG.error(LogUtil.getLogMessage("Unknown WebSocket action '" + action + "'", LogEventType.IO));
                    break;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            LOG.error(LogUtil.getLogMessage("Unexpected exception in WebSocket " + action + " on " + connection + ": "
                    + e, LogEventType.IO), e);
        }

        String loggingKey = step.getRequest() != null ? step.getRequest().getLoggingKey() : null;
        if (APITestHarness.getInstance().getTPSMonitor().isEnabled() && !StringUtils.isEmpty(loggingKey)) {
            APITestHarness.getInstance().getTPSMonitor().addToMap(loggingKey, request);
        }
        if (TankConstants.HTTP_CASE_PASS.equals(result) && step.getResponse() != null) {
            ResponseRules rules = new ResponseRules(tsc, step.getResponse());
            result = rules.processValidations(variables, "", response);
            rules.processVariables(variables, response);
        }
        LogUtil.getLogEvent().setValidationStatus(result);
        if (!APITestHarness.getInstance().isDebug()) {
            RequestRunner.reportResult(tsc, loggingKey, result, request, response);
        }
        tsc.setRequest(request);
        tsc.setResponse(response);
        return result;
    }

    private String connect(String connection, long timeoutMs, BaseRequest request, BaseResponse response) {
        if (!(tsc.getHttpClient() instanceof TankWebSocketClient client)) {
            request.setTimestamp(new Date());
            LOG.error(LogUtil.getLogMessage("The selected HTTP client (" + tsc.getHttpClient().getClass().getName()
                    + ") cannot open WebSockets. Run the job with the JDK HttpClient.", LogEventType.IO));
            return TankConstants.HTTP_CASE_FAIL;
        }
        // a script that loops connects again under the same name; the earlier connection is finished with
        TankWebSocket previous = sockets.remove(connection);
        if (previous != null) {
            previous.abort();
        }

        HDRequest hdRequest = step.getRequest();
        request.setProtocol(resolve(hdRequest.getProtocol()));
        request.setHost(resolve(hdRequest.getHost()));
        String port = resolve(hdRequest.getPort());
        request.setPort(StringUtils.isBlank(port) ? "-1" : port);
        request.setPath(StringUtils.defaultIfBlank(resolve(hdRequest.getPath()), "/"));
        for (Header query : hdRequest.getQueryString()) {
            request.addURLVariable(query.getKey(), resolve(query.getValue()));
        }
        for (Header header : hdRequest.getRequestHeaders()) {
            if (!"remove".equalsIgnoreCase(header.getAction())) {
                request.addHeader(header.getKey(), resolve(header.getValue()));
            }
        }
        Map<String, String> configuredHeaders = tsc.getParent().getHeaderMap();
        if (configuredHeaders != null) {
            configuredHeaders.forEach(request::addHeader);
        }
        request.setResponse(response);
        LogUtil.getLogEvent().setRequest(request);

        TankWebSocket socket = client.openWebSocket(request, timeoutMs);
        if (socket == null) {
            return TankConstants.HTTP_CASE_FAIL;
        }
        sockets.put(connection, socket);
        return TankConstants.HTTP_CASE_PASS;
    }

    private String send(String connection, long timeoutMs, BaseRequest request, BaseResponse response) {
        String payload = StringUtils.defaultString(variables.evaluate(
                step.getRequest() != null ? step.getRequest().getPayload() : null));
        long start = begin(request, connection, payload, "WS SEND");
        TankWebSocket socket = openSocket(connection);
        if (socket == null) {
            return TankConstants.HTTP_CASE_FAIL;
        }
        try {
            if (step.isBinary()) {
                socket.sendBinary(Base64.getDecoder().decode(payload.trim()), timeoutMs);
            } else {
                socket.sendText(payload, timeoutMs);
            }
        } catch (IOException | IllegalArgumentException e) {
            LOG.error(LogUtil.getLogMessage("WebSocket send on " + connection + " failed: " + e, LogEventType.IO));
            return TankConstants.HTTP_CASE_FAIL;
        }
        finish(response, start, STATUS_OK);
        return TankConstants.HTTP_CASE_PASS;
    }

    /**
     * @return the response to validate: the received message with status 200, or the given empty response with
     *         status 408 on timeout, or -1 if there is no open connection to wait on
     */
    private BaseResponse expect(String connection, long timeoutMs, BaseRequest request, BaseResponse response)
            throws InterruptedException {
        String match = resolve(step.getMatch());
        long start = begin(request, connection, StringUtils.defaultString(match), "WS EXPECT");
        TankWebSocket socket = sockets.get(connection);
        if (socket == null) {
            LOG.error(LogUtil.getLogMessage("No WebSocket named " + connection + " to expect a message on",
                    LogEventType.IO));
            return response;
        }
        // a connection the server has closed may still hold the message in its buffer
        TankWebSocket.Message message = socket.awaitMessage(match, timeoutMs);
        if (message == null) {
            boolean open = socket.isOpen();
            LOG.error(LogUtil.getLogMessage("WebSocket " + connection + (open
                    ? " received no matching message within " + timeoutMs + " ms"
                    : " closed before a matching message arrived"), LogEventType.IO));
            if (open) {
                finish(response, start, STATUS_TIMEOUT);
            }
            return response;
        }
        BaseResponse received = newResponse(message);
        received.setResponseBody(message.data());
        finish(received, start, STATUS_OK);
        return received;
    }

    private String close(String connection, long timeoutMs, BaseRequest request, BaseResponse response) {
        long start = begin(request, connection, "", "WS CLOSE");
        TankWebSocket socket = sockets.remove(connection);
        if (socket == null) {
            LOG.error(LogUtil.getLogMessage("No WebSocket named " + connection + " to close", LogEventType.IO));
            return TankConstants.HTTP_CASE_FAIL;
        }
        int code = NumberUtils.toInt(resolve(step.getCloseCode()), NORMAL_CLOSURE);
        // an unclean close is still a closed connection; the script carries on
        boolean clean = socket.close(code, timeoutMs);
        if (!clean) {
            LOG.warn(LogUtil.getLogMessage("WebSocket " + connection + " did not complete the close handshake",
                    LogEventType.IO));
        }
        finish(response, start, STATUS_OK);
        return TankConstants.HTTP_CASE_PASS;
    }

    private TankWebSocket openSocket(String connection) {
        TankWebSocket socket = sockets.get(connection);
        if (socket == null || !socket.isOpen()) {
            LOG.error(LogUtil.getLogMessage("WebSocket " + connection + (socket == null ? " was never connected"
                    : " is closed"), LogEventType.IO));
            return null;
        }
        return socket;
    }

    /** Stamps the request so the action is counted and logged, and returns the start time. */
    private long begin(BaseRequest request, String connection, String body, String method) {
        long start = System.currentTimeMillis();
        request.setTimestamp(new Date(start));
        request.setBody(body);
        request.logRequest("websocket:" + connection, body, method, request.getHeaderInformation(), List.of(), false);
        LogUtil.getLogEvent().setRequest(request);
        return start;
    }

    private static void finish(BaseResponse response, long start, int status) {
        response.setResponseTime(System.currentTimeMillis() - start);
        response.setHttpCode(status);
    }

    /**
     * A response of the step's format, so validations and assignments can read into the message. Without a format
     * the message decides: JSON or XML text is parsed as such, anything else is opaque.
     */
    private BaseResponse newResponse(TankWebSocket.Message message) {
        String format = step.getResponse() != null ? step.getResponse().getRespFormat() : null;
        if (StringUtils.isBlank(format)) {
            format = "binary";
            if (message != null && !message.binary()) {
                String text = message.text().stripLeading();
                if (text.startsWith("{") || text.startsWith("[")) {
                    format = ScriptConstants.JSON_TYPE;
                } else if (text.startsWith("<")) {
                    format = ScriptConstants.XML_TYPE;
                }
            }
        }
        return HttpResponseFactory.getHttpResponse(format);
    }

    /** Resolves a value that may be a function, a variable or text with embedded variables. */
    private String resolve(String value) {
        if (value == null) {
            return null;
        }
        if (ValidationUtil.isFunction(value)) {
            value = FunctionHandler.executeFunction(value, variables);
        } else if (ValidationUtil.isVariable(value)) {
            value = variables.getVariable(value);
        }
        return variables.evaluate(value);
    }
}
