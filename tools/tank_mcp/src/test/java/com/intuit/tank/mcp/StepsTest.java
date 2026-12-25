package com.intuit.tank.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

public class StepsTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    private JsonNode json(String s) {
        return mapper.readTree(s.replace('\'', '"'));
    }

    private final String a = "{'uuid':'a','type':'request','method':'GET','url':'https://x/a','modified':1,"
            + "'requestheaders':[{'key':'Cookie','value':'s=1'},{'key':'Accept','value':'*/*'}]}";
    private final String b = "{'uuid':'b','type':'request','method':'POST','url':'https://x/b'}";
    private final String c = "{'uuid':'c','type':'thinkTime','label':'think 1-2s'}";

    @Test
    public void summaryHasOneLinePerStepInRange() {
        ArrayNode summary = Steps.summarize(json("[" + a + "," + b + "," + c + "]"), mapper, 2, 10);
        assertEquals(2, summary.size());
        assertEquals(2, summary.get(0).get("n").asInt());
        assertEquals("https://x/b", summary.get(0).get("target").asString());
        assertEquals("think 1-2s", summary.get(1).get("target").asString());
    }

    @Test
    public void diffReportsChangedFieldsHeadersAddedRemovedAndMovedSteps() {
        JsonNode before = json("[" + a + "," + b + "," + c + "]");
        String a2 = a.replace("https://x/a", "#{host}/a").replace("'modified':1", "'modified':2")
                .replace(",{'key':'Accept','value':'*/*'}", "");
        String d = "{'uuid':'d','type':'request','url':'#{host}/d'}";
        JsonNode after = json("[" + c + "," + a2 + "," + d + "]");

        JsonNode diff = Steps.diff(before, after, mapper);

        assertEquals(4, diff.get("changedSteps").asInt(), diff.toString());
        assertEquals("d", diff.get("added").get(0).get("step").get("uuid").asString());
        assertEquals("b", diff.get("removed").get(0).get("uuid").asString());
        JsonNode modifiedA = diff.get("modified").get(1);
        assertEquals("a", modifiedA.get("uuid").asString());
        JsonNode changes = modifiedA.get("changes");
        assertEquals("#{host}/a", changes.get("url").get("after").asString());
        assertTrue(changes.has("requestheaders[Accept]"), changes.toString());
        assertTrue(!changes.has("modified"), "save timestamps are not changes");
        // c only moved
        assertEquals(3, diff.get("modified").get(0).get("movedFrom").asInt());
    }

    @Test
    public void noChangesMeansAnEmptyDiff() {
        JsonNode steps = json("[" + a + "," + b + "]");
        assertEquals(0, Steps.diff(steps, steps, mapper).get("changedSteps").asInt());
    }

    @Test
    public void editSetsDeletesAndInserts() {
        JsonNode steps = json("[" + a + "," + b + "]");
        ArrayNode edited = Steps.edit(steps,
                json("[{'uuid':'a','fields':{'onFail':'abort','uuid':'ignored'}}]"),
                json("['b']"),
                json("[{'afterUuid':'','step':{'label':'first'}},{'afterUuid':'a','step':{'label':'second'}}]"),
                mapper);
        assertEquals(3, edited.size());
        assertEquals("first", edited.get(0).get("label").asString());
        assertEquals("abort", edited.get(1).get("onFail").asString());
        assertEquals("a", edited.get(1).get("uuid").asString());
        assertEquals("second", edited.get(2).get("label").asString());
        // the input is not changed
        assertTrue(!steps.get(0).has("onFail"));
    }

    @Test
    public void editRejectsUnknownUuids() {
        JsonNode steps = json("[" + a + "]");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Steps.edit(steps, null, json("['nope']"), null, mapper));
        assertTrue(e.getMessage().contains("nope"));
    }
}
