package com.intuit.tank.script;

/*
 * #%L
 * Intuit Tank Api
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

/**
 * 
 * ScriptConstants constan=ts for scripts
 * 
 * @author dangleton
 * 
 */
public class ScriptConstants {

    public static final String KEY = "key";
    public static final String TIME = "time";
    public static final String LOGGING_KEY = "logging-key";
    public static final String MAX_TIME = "maxTime";
    public static final String MIN_TIME = "minTime";
    
    public static final String AUTH_USER_NAME = "userName";
    public static final String AUTH_PASSWORD = "password";
    public static final String AUTH_REALM = "realm";
    public static final String AUTH_SCHEME = "scheme";
    public static final String AUTH_HOST = "host";
    public static final String AUTH_PORT = "port";
    
    
    
    public static final String REQUEST = "request";
    public static final String COOKIE = "cookie";
    public static final String VARIABLE = "variable";
    public static final String AUTHENTICATION = "authentication";
    public static final String CLEAR = "clear";
    public static final String SLEEP = "sleep";
    public static final String THINK_TIME = "thinkTime";
    public static final String LOGIC = "logic";
    public static final String TIMER = "timer";
    public static final String WEBSOCKET = "websocket";
    public static final String AGGREGATE = "AGGREGATE";
    public static final String MULTI_PART_TYPE = "multipart";
    public static final String JSON_TYPE = "json";
    public static final String XML_TYPE = "xml";
    public static final String PLAIN_TEXT_TYPE = "plain";
    public static final String NVP_TYPE = "nvp";
    public static final String CONTENT_TYPE = "Content-Type";
    public static final String UTF = "UTF-8";

    // Aggregator specific keys for adding different times
    public static final String IS_START = "is-start";
    public static final String AGGREGATOR_PAIR = "aggregator-pair";
    public static final String SCRIPT = "script";
    public static final String TEST_DATA = "test-data";

    // actions from loginc groups.
    public static final String ACTION_TERMINATE_USER = "terminateUser";
    public static final String ACTION_ABORT_GROUP = "abortGroup";
    public static final String ACTION_ABORT_SCRIPT = "abortScript";
    public static final String ACTION_ABORT_SCRIPT_GROUP = "abortScriptGroup";
    public static final String ACTION_RESTART_PLAN = "restartPlan";
    public static final String ACTION_GOTO_PREFIX = "goto ";
    public static final String COOKIE_VALUE = "cookie-value";
    public static final String COOKIE_NAME = "cookie-name";
    public static final String COOKIE_DOMAIN = "cookie-domain";
    public static final String COOKIE_PATH = "cookie-path";

    // WebSocket step data keys. A websocket step does one action on a named connection.
    public static final String WS_ACTION = "ws-action";
    /** Name of the connection the step acts on, so a script can hold several sockets open. */
    public static final String WS_CONNECTION = "ws-connection";
    /** Milliseconds to wait: for the handshake (connect) or for a matching message (expect). */
    public static final String WS_TIMEOUT = "ws-timeout";
    /** "true" when a send step's payload is base64 for a binary message. */
    public static final String WS_BINARY = "ws-binary";
    /** Optional text an expected message must contain; empty takes the next message. */
    public static final String WS_MATCH = "ws-match";
    /** "false" keeps an expect step in the script but leaves it out of the test. */
    public static final String WS_ENABLED = "ws-enabled";
    public static final String WS_CLOSE_CODE = "ws-close-code";

    public static final String WS_ACTION_CONNECT = "connect";
    public static final String WS_ACTION_SEND = "send";
    public static final String WS_ACTION_EXPECT = "expect";
    public static final String WS_ACTION_CLOSE = "close";

    public static final String WS_DEFAULT_CONNECTION = "ws1";
    public static final String WS_PROTOCOL = "ws";
    public static final String WSS_PROTOCOL = "wss";

}
