package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

/**
 * The JSON CoPilot sends to and reads from the OpenAI Responses and Conversations APIs.
 */
public class AgentApiClientTest {

    @Test
    public void responseRequestNamesTheConversationAndNoAssistantsFields() throws Exception {
        JSONObject function = new JSONObject()
            .put("name", "get_scan_results")
            .put("description", "Latest scan")
            .put("parameters", new JSONObject().put("type", "object"));
        JSONArray input = new JSONArray().put(AgentApiClient.userMessage("hi", null));

        JSONObject body = AgentApiClient.buildResponseRequest("conv_1", "Be brief",
            Collections.singletonList(new AgentApiClient.Tool("function", function)), input);

        assertEquals(AgentApiClient.MODEL, body.getString("model"));
        assertEquals("conv_1", body.getString("conversation"));
        assertEquals("Be brief", body.getString("instructions"));
        assertFalse(body.has("assistant_id"));
        assertFalse(body.has("previous_response_id"));
        JSONObject tool = body.getJSONArray("tools").getJSONObject(0);
        assertEquals("function", tool.getString("type"));
        assertEquals("get_scan_results", tool.getString("name"));
        assertEquals("object", tool.getJSONObject("parameters").getString("type"));
        assertFalse("Responses takes function tools flat", tool.has("function"));
    }

    @Test
    public void requestWithoutToolsLeavesThemOut() throws Exception {
        JSONObject body = AgentApiClient.buildResponseRequest("conv_1", null, null, new JSONArray());
        assertFalse(body.has("tools"));
        assertFalse(body.has("instructions"));
    }

    @Test
    public void userMessagePutsTheScanFileBeforeTheText() throws Exception {
        JSONObject message = AgentApiClient.userMessage("What is wrong?", "file-abc");

        assertEquals("message", message.getString("type"));
        assertEquals("user", message.getString("role"));
        JSONArray content = message.getJSONArray("content");
        assertEquals(2, content.length());
        assertEquals("input_file", content.getJSONObject(0).getString("type"));
        assertEquals("file-abc", content.getJSONObject(0).getString("file_id"));
        assertEquals("input_text", content.getJSONObject(1).getString("type"));
        assertEquals("What is wrong?", content.getJSONObject(1).getString("text"));

        assertEquals(1, AgentApiClient.userMessage("hi", null).getJSONArray("content").length());
    }

    @Test
    public void toolOutputIsAFunctionCallOutputItem() throws Exception {
        JSONObject item = new AgentApiClient.ToolOutput("call_9", "done").toJson();
        assertEquals("function_call_output", item.getString("type"));
        assertEquals("call_9", item.getString("call_id"));
        assertEquals("done", item.getString("output"));
    }

    @Test
    public void completedResponseGivesItsTextAndFunctionCalls() throws Exception {
        JSONObject json = new JSONObject()
            .put("id", "resp_1")
            .put("status", "completed")
            .put("output", new JSONArray()
                .put(new JSONObject().put("type", "reasoning").put("id", "rs_1"))
                .put(new JSONObject()
                    .put("type", "function_call")
                    .put("id", "fc_1")
                    .put("call_id", "call_1")
                    .put("name", "run_full_scan")
                    .put("arguments", "{\"include_live_data\":false}"))
                .put(new JSONObject()
                    .put("type", "message")
                    .put("role", "assistant")
                    .put("content", new JSONArray()
                        .put(new JSONObject().put("type", "output_text").put("text", "Scanning now.")
                            .put("annotations", new JSONArray())))));

        AgentApiClient.Response response = AgentApiClient.Response.fromJson(json);

        assertTrue(response.isCompleted());
        assertNull(response.failureDescription());
        assertEquals("Scanning now.", response.outputText());
        List<AgentApiClient.FunctionCall> calls = response.functionCalls();
        assertEquals(1, calls.size());
        assertEquals("call_1", calls.get(0).callId);
        assertEquals("run_full_scan", calls.get(0).name);
        assertEquals("{\"include_live_data\":false}", calls.get(0).arguments);
    }

    @Test
    public void refusalIsShownAsTheAnswer() throws Exception {
        JSONObject json = new JSONObject()
            .put("status", "completed")
            .put("output", new JSONArray().put(new JSONObject()
                .put("type", "message")
                .put("role", "assistant")
                .put("content", new JSONArray()
                    .put(new JSONObject().put("type", "refusal").put("refusal", "I can't help with that.")))));

        assertEquals("I can't help with that.", AgentApiClient.Response.fromJson(json).outputText());
    }

    @Test
    public void failedAndIncompleteResponsesSayWhy() throws Exception {
        AgentApiClient.Response failed = AgentApiClient.Response.fromJson(new JSONObject()
            .put("status", "failed")
            .put("error", new JSONObject().put("code", "server_error").put("message", "boom")));
        assertFalse(failed.isCompleted());
        assertEquals("Response failed: boom", failed.failureDescription());

        AgentApiClient.Response incomplete = AgentApiClient.Response.fromJson(new JSONObject()
            .put("status", "incomplete")
            .put("error", JSONObject.NULL)
            .put("incomplete_details", new JSONObject().put("reason", "max_output_tokens")));
        assertEquals("Response incomplete: max_output_tokens", incomplete.failureDescription());
    }

    @Test
    public void conversationItemsKeepOnlyMessages() throws Exception {
        JSONArray items = new JSONArray()
            .put(new JSONObject().put("type", "message").put("id", "msg_2").put("role", "assistant")
                .put("content", new JSONArray().put(new JSONObject().put("type", "output_text").put("text", "P0420 is the catalyst."))))
            .put(new JSONObject().put("type", "function_call_output").put("call_id", "call_1").put("output", "{}"))
            .put(new JSONObject().put("type", "function_call").put("call_id", "call_1").put("name", "get_scan_results"))
            .put(new JSONObject().put("type", "message").put("id", "msg_1").put("role", "user")
                .put("content", new JSONArray()
                    .put(new JSONObject().put("type", "input_file").put("file_id", "file-abc"))
                    .put(new JSONObject().put("type", "input_text").put("text", "What is P0420?"))));

        List<AgentApiClient.Message> messages = AgentApiClient.Message.listFromItems(items);

        assertEquals(2, messages.size());
        assertEquals("msg_2", messages.get(0).id);
        assertEquals("assistant", messages.get(0).role);
        assertEquals("P0420 is the catalyst.", messages.get(0).content);
        assertEquals("user", messages.get(1).role);
        assertEquals("What is P0420?", messages.get(1).content);
    }

    @Test
    public void onlyConversationIdsAreServed() {
        assertTrue(AgentApiClient.Conversation.isConversationId("conv_68542dc6"));
        assertFalse(AgentApiClient.Conversation.isConversationId("thread_abc123"));
        assertFalse(AgentApiClient.Conversation.isConversationId(null));
    }

    @Test
    public void conversationMetadataIsStringsWithinLimits() throws Exception {
        JSONObject metadata = new JSONObject();
        metadata.put("year", 2014);
        metadata.put("make", "Ford");
        metadata.put("notes", new String(new char[600]).replace('\0', 'x'));
        for (int i = 0; i < 20; i++) {
            metadata.put("k" + i, "v");
        }

        JSONObject out = AgentApiClient.conversationMetadata(metadata);

        assertTrue(out.length() <= 16);
        if (out.has("year")) {
            assertEquals("2014", out.get("year"));
        }
        if (out.has("notes")) {
            assertEquals(512, out.getString("notes").length());
        }
    }
}
