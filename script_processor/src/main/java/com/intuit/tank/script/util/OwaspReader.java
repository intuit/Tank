/**
 * Copyright 2011 Intuit Inc. All Rights Reserved
 */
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

import java.io.Reader;
import java.io.StringReader;
import java.io.UnsupportedEncodingException;
import java.net.MalformedURLException;
import java.net.URLDecoder;
import java.util.*;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.intuit.tank.conversation.Cookie;
import com.intuit.tank.conversation.Header;
import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.conversation.WebSocketMessage;
import com.intuit.tank.project.RequestData;
import com.intuit.tank.project.ScriptStep;
import com.intuit.tank.script.RequestDataType;
import com.intuit.tank.script.ScriptConstants;
import com.intuit.tank.util.HeaderParser;
import com.intuit.tank.util.KeyValuePair;
import com.intuit.tank.util.WebConversationJaxbParseXML;
import com.intuit.tank.util.HeaderParser.HeaderType;
import com.intuit.tank.vm.exception.WatsParseException;

/**
 * @author dangleton patterns: Util
 */
public class OwaspReader implements RecordedScriptReader {
    private static final Logger LOG = LogManager.getLogger(OwaspReader.class);

    /**
     * private constructor to implement the Util Pattern
     */
    public OwaspReader() {
        // empty constructor
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<ScriptStep> read(String xml) throws WatsParseException {
        return read(new StringReader(xml));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<ScriptStep> read(Reader reader) throws WatsParseException {
        return recordingToSteps(new WebConversationJaxbParseXML().parseAll(reader));
    }

    public List<ScriptStep> transactionsToRequest( Collection<Transaction> entries) {
        return recordingToSteps(entries);
    }

    /** A gap this long or longer between two things the client did on a WebSocket is kept as a sleep step. */
    static final long MIN_RECORDED_PAUSE_MS = 250;

    /** Handshake headers the client generates afresh for every connection, so a script should not carry them. */
    private static final Set<String> HANDSHAKE_ONLY_HEADERS = Set.of("upgrade", "connection", "sec-websocket-key",
            "sec-websocket-version", "sec-websocket-extensions", "sec-websocket-accept");

    /** host or host:port in a URL */
    private static final java.util.regex.Pattern AUTHORITY = java.util.regex.Pattern.compile("^[a-zA-Z]+://([^/?#]+)");

    /** What is known about one recorded WebSocket connection while its messages are turned into steps. */
    private static final class Connection {
        final String name;
        boolean closed;
        /** when the client last did something on the connection, or 0 if not known yet */
        long lastClientActivity;

        Connection(String name) {
            this.name = name;
        }
    }

    /**
     * Turns a recording into script steps, in recorded order.
     * <p>
     * An ordinary transaction becomes a request step. A WebSocket session becomes one step per action:
     * <ul>
     * <li>the handshake transaction becomes a connect step</li>
     * <li>each message the client sent becomes a send step, preceded by a sleep step when the client paused</li>
     * <li>each message the server sent becomes an expect step that is switched off, so the script replays without
     * waiting for server messages until the user enables the ones that matter</li>
     * <li>a close frame, or the end of the recording, becomes a close step</li>
     * </ul>
     *
     * @param entries
     *            {@link Transaction}s and {@link WebSocketMessage}s
     */
    public List<ScriptStep> recordingToSteps(Collection<?> entries) {
        List<ScriptStep> result = new ArrayList<ScriptStep>();
        Map<String, Connection> connections = new LinkedHashMap<String, Connection>();
        for (Object entry : entries) {
            if (entry instanceof Transaction transaction) {
                ScriptStep step = transactionToResult(transaction, result.size() + 1);
                if (transaction.getConnectionId() != null) {
                    Connection connection = new Connection(ScriptConstants.WS_PROTOCOL + (connections.size() + 1));
                    connections.put(transaction.getConnectionId(), connection);
                    toConnectStep(step, connection.name);
                }
                result.add(step);
            } else if (entry instanceof WebSocketMessage message) {
                Connection connection = connections.get(message.getConnectionId());
                // no connection: its handshake was filtered out of the recording, so its messages go too
                if (connection != null && !connection.closed) {
                    addMessageSteps(result, connection, message);
                }
            }
        }
        for (Connection connection : connections.values()) {
            if (!connection.closed) {
                add(result, webSocketStep(ScriptConstants.WS_ACTION_CLOSE, connection.name));
            }
        }
        return result;
    }

    private void addMessageSteps(List<ScriptStep> result, Connection connection, WebSocketMessage message) {
        long timestamp = message.getTimestamp();
        if (connection.lastClientActivity == 0) {
            // the first message stands in for when the connection opened
            connection.lastClientActivity = timestamp;
        }
        if (message.getType() == WebSocketMessage.Type.close) {
            ScriptStep close = webSocketStep(ScriptConstants.WS_ACTION_CLOSE, connection.name);
            if (message.getCloseCode() != null) {
                addData(close, ScriptConstants.WS_CLOSE_CODE, String.valueOf(message.getCloseCode()));
            }
            add(result, close);
            connection.closed = true;
            return;
        }
        boolean binary = message.getType() == WebSocketMessage.Type.binary;
        String body = binary
                ? Base64.getEncoder().encodeToString(message.getBody() != null ? message.getBody() : new byte[0])
                : message.getBodyAsString();
        if (message.getDirection() == WebSocketMessage.Direction.client) {
            long pause = timestamp - connection.lastClientActivity;
            if (timestamp > 0 && connection.lastClientActivity > 0 && pause >= MIN_RECORDED_PAUSE_MS) {
                ScriptStep sleep = new ScriptStep();
                sleep.setType(ScriptConstants.SLEEP);
                sleep.setComments("SLEEP " + pause);
                sleep.getData().add(new RequestData(ScriptConstants.TIME, String.valueOf(pause),
                        ScriptConstants.SLEEP));
                add(result, sleep);
            }
            if (timestamp > 0) {
                connection.lastClientActivity = timestamp;
            }
            ScriptStep send = webSocketStep(ScriptConstants.WS_ACTION_SEND, connection.name);
            send.setPayload(body);
            send.setReqFormat(binary ? ScriptConstants.PLAIN_TEXT_TYPE : textFormat(body, ScriptConstants.PLAIN_TEXT_TYPE));
            if (binary) {
                addData(send, ScriptConstants.WS_BINARY, "true");
            }
            add(result, send);
        } else {
            ScriptStep expect = webSocketStep(ScriptConstants.WS_ACTION_EXPECT, connection.name);
            expect.setResponse(body);
            expect.setRespFormat(binary ? null : textFormat(body, null));
            addData(expect, ScriptConstants.WS_ENABLED, "false");
            add(result, expect);
        }
    }

    private static void add(List<ScriptStep> result, ScriptStep step) {
        step.setStepIndex(result.size() + 1);
        result.add(step);
    }

    private static ScriptStep webSocketStep(String action, String connectionName) {
        ScriptStep step = new ScriptStep();
        step.setType(ScriptConstants.WEBSOCKET);
        step.setMethod(null);
        addData(step, ScriptConstants.WS_ACTION, action);
        addData(step, ScriptConstants.WS_CONNECTION, connectionName);
        return step;
    }

    private static void addData(ScriptStep step, String key, String value) {
        step.getData().add(new RequestData(key, value, ScriptConstants.WEBSOCKET));
    }

    /** json or xml when the text is clearly one of them, otherwise the given fallback */
    private static String textFormat(String text, String fallback) {
        String start = text.stripLeading();
        if (start.startsWith("{") || start.startsWith("[")) {
            return ScriptConstants.JSON_TYPE;
        }
        if (start.startsWith("<")) {
            return ScriptConstants.XML_TYPE;
        }
        return fallback;
    }

    /** Reshapes the request step made from an upgrade handshake into a WebSocket connect step. */
    private static void toConnectStep(ScriptStep step, String connectionName) {
        boolean secure = "https".equalsIgnoreCase(step.getProtocol());
        String scheme = secure ? ScriptConstants.WSS_PROTOCOL : ScriptConstants.WS_PROTOCOL;
        step.setType(ScriptConstants.WEBSOCKET);
        step.setProtocol(scheme);
        if (step.getUrl() != null) {
            // request steps drop the port from the host name; a WebSocket often has a port of its own, so keep it
            java.util.regex.Matcher authority = AUTHORITY.matcher(step.getUrl());
            if (authority.find()) {
                step.setHostname(authority.group(1));
            }
            step.setUrl(step.getUrl().replaceFirst("^https?", scheme));
        }
        step.setResponse(null);
        step.setRespFormat(null);
        step.setMimetype(null);
        step.setPayload(null);
        step.getPostDatas().clear();
        step.getRequestheaders().removeIf(header -> header.getKey() != null
                && HANDSHAKE_ONLY_HEADERS.contains(header.getKey().toLowerCase()));
        addData(step, ScriptConstants.WS_ACTION, ScriptConstants.WS_ACTION_CONNECT);
        addData(step, ScriptConstants.WS_CONNECTION, connectionName);
    }

    /**
     * @param fromXml
     * @param currentIndex
     * @return
     * @throws MalformedURLException
     */
    private ScriptStep transactionToResult(Transaction fromXml, int currentIndex) {

        try {
            HeaderParser requestParser = new HeaderParser(HeaderType.Request,
                    fromXml.getRequest().getFirstLine(), fromXml.getRequest()
                            .getHeaders());
            HeaderParser responseParser = new HeaderParser(HeaderType.Response,
                    fromXml.getResponse().getFirstLine(), fromXml.getResponse()
                            .getHeaders());
            ScriptStep entry = new ScriptStep();
            entry.setStepIndex(currentIndex);
            entry.setType(ScriptConstants.REQUEST);

            // String url = fromXml.getUrl();
            entry.setUrl(requestParser.getUrl(fromXml.getRequest()
                    .getProtocol()));
            try {
                entry.setHostname(requestParser.getHost());
                entry.setProtocol(fromXml.getRequest().getProtocol().name());
                entry.setSimplePath(requestParser.getPath());
            } catch (Exception e) {
                LOG.error(
                        "url is not valid: ignoring host, protocol, and path",
                        e);
            }
            String mimeType = responseParser.getContentType();
            entry.setMethod(requestParser.getMethod());
            entry.setMimetype(mimeType);
            entry.setResult(responseParser.getStatusMessage());
            entry.setRequestheaders(populateHeaders(
                    requestParser.getPassThroughHeaders(),
                    RequestDataType.requestHeader.name()));
            entry.setReqFormat(findRequestFormat(requestParser.getContentType()));
            entry.setRespFormat(findResponseFormat(responseParser
                    .getContentType()));

            entry.setResponseheaders(populateHeaders(
                    responseParser.getPassThroughHeaders(),
                    RequestDataType.responseHeader.name()));

            entry.setRequestCookies(populateCookies(requestParser.getCookies(),
                    RequestDataType.requestCookie.name()));
            entry.setResponseCookies(populateCookies(
                    responseParser.getCookies(),
                    RequestDataType.responseCookie.name()));
            String bodyAsString = fromXml.getRequest().getBodyAsString();
            // entry.setPayload(bodyAsString);
            if (!StringUtils.isEmpty(bodyAsString)) {
                if (ScriptConstants.JSON_TYPE.equalsIgnoreCase(entry.getReqFormat())
                        || ScriptConstants.XML_TYPE.equalsIgnoreCase(entry.getReqFormat())
                        || ScriptConstants.PLAIN_TEXT_TYPE.equalsIgnoreCase(entry.getReqFormat())) {
                    entry.setPayload(bodyAsString);
                } else if (ScriptConstants.MULTI_PART_TYPE.equalsIgnoreCase(entry.getReqFormat())) {
                    entry.setPayload(Base64.getEncoder().encodeToString(fromXml.getRequest().getBody()));
                } else {
                    entry.setPostDatas(formDataToSet(requestParser
                            .getPostParameters(bodyAsString),
                            RequestDataType.requestPostData.name()));
                }
            }
            entry.setResponse(fromXml.getResponse().getBodyAsString());
            entry.setQueryStrings(formDataToSet(requestParser.getQueryParams(),
                    RequestDataType.queryString.name()));
            return entry;
        } catch (Exception e) {
            LOG.error("Error processing script at step "
                    + currentIndex + ": " + e.toString(), e);
            if (e instanceof RuntimeException) {
                String err = e.getCause() != null ? e.getCause().toString() : e
                        .toString();
                throw new RuntimeException("Error processing script at step "
                        + currentIndex + ": " + err);
            }
            throw new RuntimeException("Error processing script at step "
                    + currentIndex + ": " + e.toString());
        }

    }

    /**
     * @param contentType
     * @return
     */
    private String findRequestFormat(String contentType) {
        String ret = ScriptConstants.NVP_TYPE;
        if (!StringUtils.isBlank(contentType)) {
            if (contentType.toLowerCase().contains(ScriptConstants.JSON_TYPE)) {
                ret = ScriptConstants.JSON_TYPE;
            } else if (contentType.toLowerCase().contains(
                    ScriptConstants.XML_TYPE)) {
                ret = ScriptConstants.XML_TYPE;
            } else if (contentType.toLowerCase().contains(
                    ScriptConstants.PLAIN_TEXT_TYPE)) {
                ret = ScriptConstants.PLAIN_TEXT_TYPE;
            } else if (contentType.toLowerCase().contains(ScriptConstants.MULTI_PART_TYPE)) {
                ret = ScriptConstants.MULTI_PART_TYPE;
            }
        }
        return ret;
    }

    /**
     * @param contentType
     * @return
     */
    private String findResponseFormat(String contentType) {
        String ret = ScriptConstants.NVP_TYPE;
        if (!StringUtils.isEmpty(contentType)) {
            if (contentType.toLowerCase().contains(ScriptConstants.JSON_TYPE)) {
                ret = ScriptConstants.JSON_TYPE;
            } else if (contentType.toLowerCase().contains(
                    ScriptConstants.XML_TYPE)) {
                ret = ScriptConstants.XML_TYPE;
            } else if (contentType.toLowerCase().contains(
                    ScriptConstants.PLAIN_TEXT_TYPE)) {
                ret = ScriptConstants.PLAIN_TEXT_TYPE;
            }
        }
        return ret;
    }

    private Set<RequestData> populateCookies(List<Cookie> list, String type) {
        Set<RequestData> cs = new HashSet<RequestData>();
        if (list != null) {
            for (Cookie c : list) {
                RequestData cookie = new RequestData();
                cookie.setType(type);
                cookie.setKey(c.getKey());
                cookie.setValue(c.getValue());
                cs.add(cookie);
            }
        }
        return cs;
    }

    private Set<RequestData> populateHeaders(List<Header> headers, String type) {
        return headers.stream().map(h -> new RequestData(h.getKey(), h.getValue(), type)).collect(Collectors.toSet());
    }

    /**
     * @param params
     * @param type
     * @return
     */
    private Set<RequestData> formDataToSet(List<KeyValuePair> params,
            String type) {
        Set<RequestData> map = new HashSet<RequestData>();
        if (params != null) {
            for (KeyValuePair param : params) {
                String name = param.getKey();
                String value = param.getValue();
                if (value != null) {
                    try {
                        value = URLDecoder.decode(value, ScriptConstants.UTF);
                    } catch (UnsupportedEncodingException e) {
                        // never happens since utf-8 is universally supported
                    }
                    value = value.replaceAll("[\\r\\n]", "").replaceAll(
                            ">\\s+<", "><");
                }
                RequestData data = new RequestData();
                data.setKey(name);
                data.setValue(value);
                data.setType(type);

                map.add(data);
            }
        }
        return map;
    }

    /**
     * @param response
     * @return
     * @throws JSONException
     */
    public static Set<RequestData> rawJsonToSet(String response)
            throws JSONException {
        JSONObject jsonObject = new JSONObject(response);
        String[] names = JSONObject.getNames(jsonObject);
        List<RequestData> itemList = new ArrayList<RequestData>();
        for (String name : names) {
            traverse(name, jsonObject, itemList, new RequestDataBuilder(
                    RequestDataType.requestPostData.name()));
        }

        return new LinkedHashSet<RequestData>(itemList);
    }

    private static void traverse(String name, JSONObject jsonObject,
            List<RequestData> itemList, RequestDataBuilder dataItem) {
        try {
            Object childObject = jsonObject.get(name);
            if (childObject instanceof JSONArray) {
                JSONArray jsonArray = (JSONArray) childObject;
                dataItem.addPathElement(name);
                for (int i = 0; i < jsonArray.length(); i++) {
                    Object child = jsonArray.get(i);
                    RequestDataBuilder copy = dataItem.copy();
                    copy.addPathElement("[" + i + "]");
                    if (child instanceof JSONObject) {
                        JSONObject childJson = (JSONObject) child;
                        String[] names = JSONObject.getNames(childJson);
                        for (String childName : names) {
                            traverse(childName, childJson, itemList, copy);

                        }
                    }
                }
            } else if (childObject instanceof JSONObject) {
                JSONObject childJson = (JSONObject) childObject;
                String[] names = JSONObject.getNames(childJson);
                dataItem.addPathElement(name);
                if (names != null) {
                    for (String childName : names) {
                        traverse(childName, childJson, itemList, dataItem.copy());
                    }
                }
            } else {
                RequestData item = dataItem.build(name,
                        jsonObject.getString(name));
                itemList.add(item);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
