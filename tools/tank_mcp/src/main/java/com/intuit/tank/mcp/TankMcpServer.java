/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stdio MCP server over the Tank /v2 API. Configure it with environment variables:
 * <ul>
 * <li>TANK_URL: the controller's base URL, with its context path if it has one</li>
 * <li>TANK_TOKEN: a user API token</li>
 * <li>TANK_MCP_HOME: where snapshots, downloads and replays go (default ~/.tank-mcp)</li>
 * <li>TANK_DEBUGGER_JAR: the Tank-Debugger-all.jar replays run (default: downloaded from the controller)</li>
 * </ul>
 */
public final class TankMcpServer {

    private static final Logger LOG = LoggerFactory.getLogger(TankMcpServer.class);

    static final String INSTRUCTIONS = """
            Tools for building and fixing Tank load-test scripts on the Tank controller at TANK_URL.
            Steps are numbered from 1 and identified by uuid. Read a script with get_script_steps (summary first,
            then view=full for the steps you need). Tools that change a script save a snapshot first and return its
            path: tell the user the path, and undo with restore_script_snapshot. Preview with preview_filters or
            replace_in_steps before saving. Tank variables are written #{name}. A fresh recording goes through
            analyze_script, suggest_filters (drafts only), create_filter, preview_filters, apply_filters_to_script,
            then apply_correlation (dry_run first); create nothing the user hasn't approved. JSON lookups are slash
            paths with arrays from 1 (/data/items[1]/id), never JSONPath. replay sends real requests to the hosts
            in the script: replay only what the user asked for.""";

    private TankMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && ("--version".equals(args[0]) || "--help".equals(args[0]))) {
            System.err.println("Tank MCP server " + version() + ". Set TANK_URL and TANK_TOKEN, then start it from an MCP client.");
            return;
        }
        JsonMapper mapper = JsonMapper.builder().build();
        Path home = Path.of(System.getenv().getOrDefault("TANK_MCP_HOME",
                Path.of(System.getProperty("user.home"), ".tank-mcp").toString()));
        TankApi api;
        try {
            api = new TankApi(System.getenv("TANK_URL"), System.getenv("TANK_TOKEN"), mapper);
        } catch (IllegalArgumentException e) {
            System.err.println("Tank MCP server: " + e.getMessage() + ". Set TANK_URL and TANK_TOKEN in the MCP client's config.");
            System.exit(2);
            return;
        }
        String debuggerJar = System.getenv("TANK_DEBUGGER_JAR");
        ReplayManager replays = new ReplayManager(home.resolve("runs"),
                ReplayManager.debuggerLauncher(api.baseUrl(), new ReplayManager.DebuggerJar(
                        debuggerJar == null || debuggerJar.isBlank() ? null : Path.of(debuggerJar),
                        home.resolve("tools").resolve("Tank-Debugger-all.jar"), api)),
                Map.of("TANK_TOKEN", api.token()), 8, mapper);
        TankTools tools = new TankTools(api, new SnapshotStore(home.resolve("snapshots"), mapper), home.resolve("downloads"),
                mapper, replays);

        // the client closing stdin means it is done with this server: exit, or the process lingers
        CountDownLatch done = new CountDownLatch(1);
        InputStream in = signalingEndOfInput(System.in, done::countDown);
        McpSyncServer server = McpServer.sync(new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in, System.out))
                .serverInfo("tank", version())
                .instructions(INSTRUCTIONS)
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(specifications(tools, mapper))
                .build();
        LOG.info("Tank MCP server {} started for {}", version(), api.baseUrl());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            replays.shutdown();
            server.closeGracefully();
            done.countDown();
        }));
        done.await();
        LOG.info("Input closed; stopping");
        System.exit(0); // runs the shutdown hook, which cancels running replays
    }

    /** Passes reads through, and calls onEnd the first time the stream ends or fails */
    static InputStream signalingEndOfInput(InputStream in, Runnable onEnd) {
        return new FilterInputStream(in) {
            private boolean ended;

            private int check(int result) {
                if (result == -1) {
                    end();
                }
                return result;
            }

            private synchronized void end() {
                if (!ended) {
                    ended = true;
                    onEnd.run();
                }
            }

            @Override
            public int read() throws IOException {
                try {
                    return check(super.read());
                } catch (IOException e) {
                    end();
                    throw e;
                }
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                try {
                    return check(super.read(b, off, len));
                } catch (IOException e) {
                    end();
                    throw e;
                }
            }
        };
    }

    static List<SyncToolSpecification> specifications(TankTools tools, JsonMapper mapper) {
        return tools.tools().stream().map(tool -> SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder(tool.name(), tool.inputSchema())
                        .description(tool.description())
                        .annotations(ToolAnnotations.builder()
                                .readOnlyHint(tool.readOnly())
                                .destructiveHint(tool.destructive())
                                .openWorldHint(false)
                                .build())
                        .build())
                .callHandler((exchange, request) -> toResult(
                        tools.call(tool.name(), mapper.valueToTree(request.arguments() == null ? Map.of() : request.arguments())), mapper))
                .build())
                .toList();
    }

    static CallToolResult toResult(TankTools.Result result, JsonMapper mapper) {
        if (result.isError()) {
            return CallToolResult.builder().addTextContent(result.error()).isError(true).build();
        }
        JsonNode json = result.json();
        String text = json.isString() ? json.asString() : mapper.writerWithDefaultPrettyPrinter().writeValueAsString(json);
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    static String version() {
        Properties props = new Properties();
        try (InputStream in = TankMcpServer.class.getResourceAsStream(
                "/META-INF/maven/com.intuit.tank/tank-mcp/pom.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException e) {
            // unknown version
        }
        return props.getProperty("version", "dev");
    }
}
