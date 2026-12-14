package com.intuit.tank.harness;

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
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.http.protocol.HTTP;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.vm.api.enumerated.AgentCommand;
import com.intuit.tank.vm.common.AgentCommandAuth;

public class CommandListener {

    private static final Logger LOG = LogManager.getLogger(CommandListener.class);

    private static boolean started = false;

    private static final int MAX_RETRIES = 180;

    private static final long RETRY_SLEEP = 1000; // 1 second

    private static final String LEGACY_STATUS_PATH = "/staus";

    private static final String AUTHORIZATION = "Authorization";

    /** The token commands must carry; blank accepts every command */
    private static volatile String commandToken;

    public static void main(String[] args) {
        APITestHarness.getInstance();
        startHttpServer(8080);
        System.out.println("Listening for requests");
    }

    public synchronized static void startHttpServer(int port) {
        startHttpServer(port, null);
    }

    /**
     * @param token the token the agent calls the controller with; commands must carry it as
     *              {@code Authorization: Bearer}, unless it is blank
     */
    public synchronized static void startHttpServer(int port, String token) {
        if (!started) {
            commandToken = token;
            int attempt = 1;
            while (attempt <= MAX_RETRIES) {
                try {
                    HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
                    HttpContext context = server.createContext("/");
                    context.setHandler(CommandListener::handleRequest);
                    server.start();
                    LOG.info(LogUtil.getLogMessage("Successful! Starting httpserver on port " + port));
                    started = true;
                    return;
                } catch (BindException e) {
                    LOG.info(LogUtil.getLogMessage("Attempt " + attempt + ": Port " + port + " is currently in use. Waiting..."));
                    try {
                        Thread.sleep(RETRY_SLEEP);
                    } catch (InterruptedException ignored) {}
                } catch (IOException e) {
                    LOG.error(LogUtil.getLogMessage("Attempt " + attempt + ": Error starting httpServer: " + e), e);
                    throw new RuntimeException(e);
                }
                attempt++;
        }
            LOG.error(LogUtil.getLogMessage("Maximum attempts reached. Unable to start server. Terminating instance"));
            throw new RuntimeException("Maximum attempts reached. Unable to start server.");
        }
    }

    private static void handleRequest(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        boolean authorized = AgentCommandAuth.isAuthorized(commandToken,
                exchange.getRequestHeaders().getFirst(AUTHORIZATION));
        // a kill exits the JVM, so it runs only after the reply has been written
        boolean kill = authorized && path.startsWith(AgentCommand.kill.getPath());
        try {
            String response;
            int code;
            if (!authorized) {
                LOG.warn(LogUtil.getLogMessage("Rejected command " + path + " from " + exchange.getRemoteAddress()
                        + ": missing or wrong agent token"));
                response = "Unauthorized";
                code = 401;
            } else {
                try {
                    response = applyHttpPathCommand(path);
                    code = 202;
                } catch (UnsupportedOperationException ignored) {
                    response = "Not Found";
                    code = 404;
                } catch (RuntimeException e) {
                    if (!path.startsWith(AgentCommand.reload_script.getPath())) {
                        throw e;
                    }
                    // a script reload reports its outcome: 409 when the agent turned the script down, 500 when
                    // it could not fetch it. The controller shows the reason to the user
                    boolean turnedDown = e instanceof IllegalStateException || e instanceof IllegalArgumentException;
                    if (!turnedDown) {
                        LOG.error(LogUtil.getLogMessage("Command " + path + " failed: " + e), e);
                    }
                    response = String.valueOf(e.getMessage());
                    code = turnedDown ? 409 : 500;
                }
                LOG.info(LogUtil.getLogMessage(response));
            }

            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set(HTTP.CONTENT_TYPE, "text/plain");
            exchange.getResponseHeaders().set(HTTP.SERVER_HEADER,"Intuit Tank Agent/4.0.0");
            exchange.sendResponseHeaders(code, body.length);
            OutputStream os = exchange.getResponseBody();
            os.write(body);
            os.close();
            exchange.close();
        } catch (IOException e) {
            LOG.info(LogUtil.getLogMessage("Failed to handle controller command"), e);
        } finally {
            if (kill) {
                killAction.run();
            }
        }
    }

    private static String applyHttpPathCommand(String path) {
        if (path.equals(AgentCommand.start.getPath()) || path.equals(AgentCommand.run.getPath())) {
            LOG.info(LogUtil.getLogMessage("Received START command - launching test threads for job " +
                    APITestHarness.getInstance().getAgentRunData().getJobId()));
            executeCommand(AgentCommand.start);
            return "Received command " + path + ", Starting Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.stop.getPath())) {
            executeCommand(AgentCommand.stop);
            return "Received command " + path + ", Stopping Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.kill.getPath())) {
            // handleRequest runs the kill once this reply is sent
            return "Received command " + path + ", Killing Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.pause.getPath())) {
            executeCommand(AgentCommand.pause);
            return "Received command " + path + ", Pausing Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.pause_ramp.getPath())) {
            executeCommand(AgentCommand.pause_ramp);
            return "Received command " + path + ", Pausing Ramp for Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.resume_ramp.getPath())) {
            executeCommand(AgentCommand.resume_ramp);
            return "Received command " + path + ", Resume Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        if (path.startsWith(AgentCommand.reload_script.getPath())) {
            // done before replying, so the controller learns whether the new script was taken
            executeCommand(AgentCommand.reload_script);
            return "Received command " + path + ", Reloaded script for Test JobId=" + APITestHarness.getInstance().getAgentRunData().getJobId();
        }
        // the path used to be spelled /staus; keep answering there for callers that still use it
        if (path.startsWith(AgentCommand.status.getPath()) || path.startsWith(LEGACY_STATUS_PATH)) {
            return APITestHarness.getInstance().getStatus().toString();
        }
        throw new UnsupportedOperationException("Unknown command path: " + path);
    }

    /** What a kill command does; replaced in tests so they do not exit the JVM. */
    static volatile Runnable killAction = () -> System.exit(0);

    public static void applyCommand(String command) {
        if (command == null) {
            throw new UnsupportedOperationException("Unknown command: null");
        }
        switch (command) {
            case "start", "run" -> executeCommand(AgentCommand.start);
            case "stop" -> executeCommand(AgentCommand.stop);
            case "kill" -> executeCommand(AgentCommand.kill);
            case "pause" -> executeCommand(AgentCommand.pause);
            case "pause_ramp" -> executeCommand(AgentCommand.pause_ramp);
            case "resume_ramp", "resume" -> executeCommand(AgentCommand.resume_ramp);
            case "status" -> executeCommand(AgentCommand.status);
            case "reload_script" -> executeCommand(AgentCommand.reload_script);
            default -> throw new UnsupportedOperationException("Unknown command: " + command);
        }
    }

    private static void executeCommand(AgentCommand command) {
        switch (command) {
            case start, run -> startTest();
            case stop -> APITestHarness.getInstance().setCommand(AgentCommand.stop);
            case kill -> killAction.run();
            case pause -> APITestHarness.getInstance().setCommand(AgentCommand.pause);
            case pause_ramp -> APITestHarness.getInstance().setCommand(AgentCommand.pause_ramp);
            case resume_ramp -> APITestHarness.getInstance().setCommand(AgentCommand.resume_ramp);
            case reload_script -> APITestHarness.getInstance().reloadScript();
            case status -> {
                // reporting status must not change what the agent is doing
            }
            default -> throw new UnsupportedOperationException("Unknown command: " + command);
        }
    }

    public static void startTest() {
        Thread thread = new Thread( () -> APITestHarness.getInstance().runConcurrentTestPlans());
        thread.setDaemon(true);
        thread.start();
    }
}
