package com.obddroid.features.copilot.data.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.obddroid.features.copilot.data.AgentApiClient;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A tool that requires confirmation runs only on the user's answer in the app, never on a
 * "confirm" argument the model supplies (review P-5).
 */
public class AgentToolExecutorConfirmationTest {

    private static final String DESTRUCTIVE = "clear_fault_codes";
    private static final String HARMLESS = "get_scan_results";
    private static final String MESSAGE = "Clear all fault codes?";

    /** Stands in for a tool; records what it was run with. */
    private static final class FakeTool implements AgentTool {
        final String name;
        final boolean needsConfirmation;
        final List<JSONObject> runs = new ArrayList<>();

        FakeTool(String name, boolean needsConfirmation) {
            this.name = name;
            this.needsConfirmation = needsConfirmation;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String execute(Context context, JSONObject parameters) {
            runs.add(parameters);
            return name + " ran";
        }

        @Override
        public boolean requiresConfirmation() {
            return needsConfirmation;
        }

        @Override
        public String getConfirmationMessage(JSONObject parameters) {
            return MESSAGE;
        }
    }

    /** Answers every confirmation the same way and records what the user was shown. */
    private static final class FakeUser implements ToolConfirmation {
        final boolean answer;
        final List<String> shown = new ArrayList<>();

        FakeUser(boolean answer) {
            this.answer = answer;
        }

        @Override
        public boolean confirm(String toolName, String message) {
            shown.add(toolName + ": " + message);
            return answer;
        }
    }

    private final FakeTool clear = new FakeTool(DESTRUCTIVE, true);
    private final FakeTool read = new FakeTool(HARMLESS, false);
    private final AgentToolExecutor executor =
        new AgentToolExecutor(null, Arrays.asList(clear, read));

    private static List<AgentApiClient.FunctionCall> call(String name, String arguments) {
        return Collections.singletonList(new AgentApiClient.FunctionCall("call_1", name, arguments));
    }

    @Test
    public void modelConfirmWithNoOneToAskDoesNotRun() {
        List<AgentToolExecutor.ToolCallResult> results =
            executor.executeToolCalls(call(DESTRUCTIVE, "{\"confirm\":true}"), null);

        assertTrue(clear.runs.isEmpty());
        assertEquals(1, results.size());
        assertEquals("call_1", results.get(0).toolCallId);
        assertFalse(results.get(0).success);
        assertTrue(results.get(0).output, results.get(0).output.contains("did not confirm"));
    }

    @Test
    public void modelConfirmIsOverruledWhenTheUserSaysNo() {
        FakeUser user = new FakeUser(false);

        List<AgentToolExecutor.ToolCallResult> results =
            executor.executeToolCalls(call(DESTRUCTIVE, "{\"confirm\":true}"), user);

        assertTrue(clear.runs.isEmpty());
        assertFalse(results.get(0).success);
        assertEquals(Collections.singletonList(DESTRUCTIVE + ": " + MESSAGE), user.shown);
    }

    @Test
    public void runsOnlyAfterTheUserConfirmsAndWithoutTheModelsFlag() {
        FakeUser user = new FakeUser(true);

        List<AgentToolExecutor.ToolCallResult> results =
            executor.executeToolCalls(call(DESTRUCTIVE, "{\"confirm\":false}"), user);

        assertEquals(1, user.shown.size());
        assertEquals(1, clear.runs.size());
        assertFalse(clear.runs.get(0).has(AgentToolExecutor.MODEL_CONFIRM_ARGUMENT));
        assertTrue(results.get(0).success);
        assertEquals(DESTRUCTIVE + " ran", results.get(0).output);
    }

    @Test
    public void userIsAskedEachTimeTheToolIsCalled() {
        FakeUser user = new FakeUser(true);

        executor.executeToolCalls(call(DESTRUCTIVE, "{}"), user);
        executor.executeToolCalls(call(DESTRUCTIVE, ""), user);

        assertEquals(2, user.shown.size());
        assertEquals(2, clear.runs.size());
    }

    @Test
    public void toolsWithoutConfirmationRunWithoutAsking() {
        FakeUser user = new FakeUser(false);

        List<AgentToolExecutor.ToolCallResult> results =
            executor.executeToolCalls(call(HARMLESS, "{}"), user);

        assertTrue(user.shown.isEmpty());
        assertEquals(1, read.runs.size());
        assertTrue(results.get(0).success);
    }

    @Test
    public void clearFaultCodesIsMarkedForConfirmation() {
        assertTrue(new ClearFaultCodesTool().requiresConfirmation());
    }

    @Test
    public void clearFaultCodesSchemaNoLongerAsksTheModelToConfirm() throws Exception {
        JSONObject clearSchema = null;
        for (AgentApiClient.Tool tool : executor.getToolSchemas()) {
            if (DESTRUCTIVE.equals(tool.function.getString("name"))) {
                clearSchema = tool.function;
            }
        }
        assertTrue(clearSchema != null);
        JSONObject parameters = clearSchema.getJSONObject("parameters");
        assertNull(parameters.getJSONObject("properties").opt(AgentToolExecutor.MODEL_CONFIRM_ARGUMENT));
        assertEquals(0, parameters.getJSONArray("required").length());
    }
}
