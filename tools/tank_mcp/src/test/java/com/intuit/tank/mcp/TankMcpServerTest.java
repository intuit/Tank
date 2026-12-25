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
        assertEquals(23, specs.size());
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
}
