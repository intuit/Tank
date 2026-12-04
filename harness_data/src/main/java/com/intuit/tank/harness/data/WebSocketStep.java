package com.intuit.tank.harness.data;

/*
 * #%L
 * Harness Data
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

/**
 * One action on a WebSocket connection: connect, send, expect or close. The connection is named, so a script can hold
 * several open and run other steps in between.
 * <p>
 * The request carries what the action sends (handshake URL and headers for connect, the message payload for send); the
 * response carries the validations and assignments an expect step applies to the message it receives.
 */
@XmlType(name = "webSocketStep", propOrder = { "name", "scriptGroupName", "comments", "onFail", "action",
        "connection", "timeout", "match", "binary", "closeCode", "request",
        "response" }, namespace = HarnessDataNamespace.NAMESPACE_V1)
@XmlAccessorType(XmlAccessType.FIELD)
@XmlRootElement
public class WebSocketStep extends TestStep implements FailableStep {

    @XmlAttribute
    private String name;
    @XmlAttribute
    private String scriptGroupName;
    @XmlAttribute(name = "description")
    private String comments;
    @XmlAttribute
    private String onFail;
    @XmlAttribute
    private String action;
    @XmlAttribute
    private String connection;
    /** Milliseconds, as text so it can hold a variable. */
    @XmlAttribute
    private String timeout;
    @XmlAttribute
    private String match;
    @XmlAttribute
    private boolean binary;
    @XmlAttribute
    private String closeCode;
    @XmlElement(name = "request")
    private HDRequest request;
    @XmlElement(name = "response")
    private HDResponse response;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getScriptGroupName() {
        return scriptGroupName;
    }

    public void setScriptGroupName(String scriptGroupName) {
        this.scriptGroupName = scriptGroupName;
    }

    public String getComments() {
        return comments;
    }

    public void setComments(String comments) {
        this.comments = comments;
    }

    @Override
    public String getOnFail() {
        return onFail;
    }

    public void setOnFail(String onFail) {
        this.onFail = onFail;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getConnection() {
        return connection;
    }

    public void setConnection(String connection) {
        this.connection = connection;
    }

    public String getTimeout() {
        return timeout;
    }

    public void setTimeout(String timeout) {
        this.timeout = timeout;
    }

    public String getMatch() {
        return match;
    }

    public void setMatch(String match) {
        this.match = match;
    }

    public boolean isBinary() {
        return binary;
    }

    public void setBinary(boolean binary) {
        this.binary = binary;
    }

    public String getCloseCode() {
        return closeCode;
    }

    public void setCloseCode(String closeCode) {
        this.closeCode = closeCode;
    }

    public HDRequest getRequest() {
        return request;
    }

    public void setRequest(HDRequest request) {
        this.request = request;
    }

    public HDResponse getResponse() {
        return response;
    }

    public void setResponse(HDResponse response) {
        this.response = response;
    }

    @Override
    public String getInfo() {
        return "WebSocket " + action + " (" + connection + ")";
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + " : " + name;
    }
}
