package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

public class TankMcpServerTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @TempDir
    Path home;

    private TankTools tools(String url) {
        return new TankTools(new TankApi(url, "tok", mapper), new SnapshotStore(home, mapper), home, mapper);
    }

    @Test
    public void everyToolIsRegisteredWithASchemaAndHints() {
        List<SyncToolSpecification> specs = TankMcpServer.specifications(tools("http://localhost:1"), mapper);
        assertEquals(27, specs.size());
        for (SyncToolSpecification spec : specs) {
            McpSchema.Tool tool = spec.tool();
            assertEquals("object", tool.inputSchema().get("type"), tool.name());
            assertTrue(tool.description().length() > 10, tool.name());
            assertFalse(tool.annotations().readOnlyHint() && tool.annotations().destructiveHint(), tool.name());
        }
        SyncToolSpecification edit = specs.stream().filter(s -> s.tool().name().equals("edit_script_steps")).findFirst().orElseThrow();
        assertTrue(edit.tool().annotations().destructiveHint());
        assertEquals(List.of("script_id"), edit.tool().inputSchema().get("required"));
    }

    @Test
    public void replayToolsAreAddedWithAReplayManager() {
        ReplayManager replays = new ReplayManager(home.resolve("runs"), spec -> List.of("true"), Map.of(), 1, mapper);
        try {
            TankTools tools = new TankTools(new TankApi("http://localhost:1", "tok", mapper), new SnapshotStore(home, mapper),
                    home, mapper, replays);
            List<String> names = tools.tools().stream().map(TankTools.ToolDef::name).toList();
            assertEquals(33, names.size());
            assertTrue(names.containsAll(List.of("replay", "get_replay", "get_replay_step", "list_replays",
                    "get_replay_files", "cancel_replay")));
        } finally {
            replays.shutdown();
        }
    }

    @Test
    public void callsGoThroughTheHandlerAndErrorsAreFlagged() throws Exception {
        try (FakeTank tank = new FakeTank()) {
            tank.on("GET /v2/filters", 200, "{\"filters\":[]}");
            List<SyncToolSpecification> specs = TankMcpServer.specifications(tools(tank.url()), mapper);
            SyncToolSpecification list = specs.stream().filter(s -> s.tool().name().equals("list_filters")).findFirst().orElseThrow();

            CallToolResult result = list.callHandler().apply(null, new McpSchema.CallToolRequest("list_filters", Map.of(), null));
            assertFalse(result.isError());
            assertTrue(((McpSchema.TextContent) result.content().get(0)).text().contains("filters"));

            SyncToolSpecification get = specs.stream().filter(s -> s.tool().name().equals("get_filter")).findFirst().orElseThrow();
            CallToolResult error = get.callHandler().apply(null, new McpSchema.CallToolRequest("get_filter", Map.of(), null));
            assertTrue(error.isError());
        }
    }

    @Test
    public void endOfInputIsSignalledOnce() throws Exception {
        java.util.concurrent.atomic.AtomicInteger ends = new java.util.concurrent.atomic.AtomicInteger();
        java.io.InputStream in = TankMcpServer.signalingEndOfInput(
                new java.io.ByteArrayInputStream("ab".getBytes(java.nio.charset.StandardCharsets.UTF_8)), ends::incrementAndGet);
        assertEquals('a', in.read());
        assertEquals(1, in.read(new byte[4], 0, 4));
        assertEquals(0, ends.get(), "not ended while there is input");
        assertEquals(-1, in.read());
        assertEquals(-1, in.read(new byte[4], 0, 4));
        assertEquals(1, ends.get());
    }
}
