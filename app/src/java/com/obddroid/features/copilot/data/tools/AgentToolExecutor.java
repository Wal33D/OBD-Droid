package com.obddroid.features.copilot.data.tools;

import android.content.Context;
import android.util.Log;

import com.obddroid.features.copilot.data.AgentApiClient;
import com.obddroid.features.copilot.data.VehicleScans;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dispatcher for Agent API tool calls.
 * Routes tool requests to appropriate handlers and returns results.
 *
 * Thread-safe and supports async execution.
 */
public class AgentToolExecutor {

    private static final String TAG = "AgentToolExecutor";
    /** The argument a model might pass to claim the user agreed; it is dropped, never read. */
    static final String MODEL_CONFIRM_ARGUMENT = "confirm";

    private final Map<String, AgentTool> tools;
    private final Context context;

    /** The tools for one message, which read only the scans given. */
    public AgentToolExecutor(Context context, VehicleScans scans) {
        this(context.getApplicationContext(), Arrays.asList(
            new RunFullScanTool(),
            new GetScanResultsTool(scans),
            new ClearFaultCodesTool(),
            new AnalyzeDtcsTool(scans),
            new ExportReportTool(scans),
            new OpenScreenTool()));
    }

    AgentToolExecutor(Context context, List<AgentTool> toolList) {
        this.context = context;
        this.tools = new HashMap<>();
        for (AgentTool tool : toolList) {
            tools.put(tool.getName(), tool);
        }
        Log.i(TAG, "Registered " + tools.size() + " tools: " + tools.keySet());
    }

    /**
     * Execute the function_call items of a response.
     * Returns one output per call, to send back as function_call_output items; a call that
     * fails gets its error as the output, so every call_id is answered.
     *
     * @param confirmation asks the user in the app before a tool that needs confirmation runs;
     *     null means no one can be asked, so such tools do not run
     */
    public List<ToolCallResult> executeToolCalls(List<AgentApiClient.FunctionCall> toolCalls,
                                                 ToolConfirmation confirmation) {
        List<ToolCallResult> results = new ArrayList<>();

        for (AgentApiClient.FunctionCall toolCall : toolCalls) {
            String toolCallId = toolCall.callId;
            String toolName = toolCall.name;

            Log.i(TAG, "Executing tool: " + toolName + " (call ID: " + toolCallId + ")");

            try {
                JSONObject parameters = new JSONObject(
                    toolCall.arguments == null || toolCall.arguments.isEmpty() ? "{}" : toolCall.arguments);
                String output = executeTool(toolName, parameters, confirmation);
                results.add(new ToolCallResult(toolCallId, output, true));

                Log.i(TAG, "Tool " + toolName + " succeeded: " + output.length() + " characters");

            } catch (Exception e) {
                String error = "Tool execution failed: " + e.getMessage();
                results.add(new ToolCallResult(toolCallId, error, false));

                Log.e(TAG, "Tool " + toolName + " failed", e);
            }
        }

        return results;
    }

    /**
     * Execute a single tool by name with parameters.
     * A tool that requires confirmation runs only after the user confirms in the app's own
     * dialog; a "confirm" argument from the model is removed and counts for nothing.
     */
    public String executeTool(String toolName, JSONObject parameters,
                              ToolConfirmation confirmation) throws Exception {
        AgentTool tool = tools.get(toolName);

        if (tool == null) {
            throw new Exception("Unknown tool: " + toolName + ". Available tools: " + tools.keySet());
        }

        if (tool.requiresConfirmation()) {
            parameters.remove(MODEL_CONFIRM_ARGUMENT);
            String message = tool.getConfirmationMessage(parameters);
            if (confirmation == null || !confirmation.confirm(toolName, message)) {
                Log.i(TAG, "Tool " + toolName + " not confirmed by the user; not run");
                throw new Exception("Not run: the user did not confirm " + toolName +
                    " in the app, so nothing was changed. Do not call it again unless the user asks.");
            }
            Log.i(TAG, "Tool " + toolName + " confirmed by the user in the app");
        }

        return tool.execute(context, parameters);
    }

    /**
     * Check if a tool requires user confirmation.
     */
    public boolean toolRequiresConfirmation(String toolName) {
        AgentTool tool = tools.get(toolName);
        return tool != null && tool.requiresConfirmation();
    }

    /**
     * Get confirmation message for a tool.
     */
    public String getConfirmationMessage(String toolName, JSONObject parameters) {
        AgentTool tool = tools.get(toolName);
        if (tool != null) {
            return tool.getConfirmationMessage(parameters);
        }
        return "Execute " + toolName + "?";
    }

    /**
     * Get the function tool definitions sent with every response request.
     * Uploaded scan reports reach the model as input_file parts, so there is no file_search tool.
     */
    public List<AgentApiClient.Tool> getToolSchemas() {
        List<AgentApiClient.Tool> toolList = new ArrayList<>();

        try {
            // run_full_scan
            JSONObject runFullScanFunc = new JSONObject();
            runFullScanFunc.put("name", "run_full_scan");
            runFullScanFunc.put("description", "Execute comprehensive OBD diagnostic scan including DTCs, live data, freeze frames, and monitors");
            runFullScanFunc.put("parameters", new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject())
                .put("required", new JSONArray())
            );
            toolList.add(new AgentApiClient.Tool("function", runFullScanFunc));

            // get_scan_results
            JSONObject getScanResultsFunc = new JSONObject();
            getScanResultsFunc.put("name", "get_scan_results");
            getScanResultsFunc.put("description", "Retrieve latest scan results or specific scan by ID");
            getScanResultsFunc.put("parameters", new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject())
                .put("required", new JSONArray())
            );
            toolList.add(new AgentApiClient.Tool("function", getScanResultsFunc));

            // clear_fault_codes
            JSONObject clearFaultCodesFunc = new JSONObject();
            clearFaultCodesFunc.put("name", "clear_fault_codes");
            clearFaultCodesFunc.put("description", "Clear diagnostic trouble codes (OBD Service 04). " +
                "The app asks the user to confirm in its own dialog first; if they decline, nothing is cleared.");
            clearFaultCodesFunc.put("parameters", new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject())
                .put("required", new JSONArray())
            );
            toolList.add(new AgentApiClient.Tool("function", clearFaultCodesFunc));

            // analyze_dtcs
            JSONObject analyzeDtcsFunc = new JSONObject();
            analyzeDtcsFunc.put("name", "analyze_dtcs");
            analyzeDtcsFunc.put("description", "Perform AI diagnostic analysis on fault codes with detailed repair recommendations");
            analyzeDtcsFunc.put("parameters", new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject())
                .put("required", new JSONArray())
            );
            toolList.add(new AgentApiClient.Tool("function", analyzeDtcsFunc));

            // export_report
            JSONObject exportReportFunc = new JSONObject();
            exportReportFunc.put("name", "export_report");
            exportReportFunc.put("description", "Generate and share scan report in various formats");
            JSONObject exportParams = new JSONObject();
            exportParams.put("type", "object");
            exportParams.put("properties", new JSONObject()
                .put("format", new JSONObject()
                    .put("type", "string")
                    .put("enum", new JSONArray().put("markdown").put("json").put("zip"))
                    .put("description", "Report format"))
            );
            exportParams.put("required", new JSONArray());
            exportReportFunc.put("parameters", exportParams);
            toolList.add(new AgentApiClient.Tool("function", exportReportFunc));

            // open_screen
            JSONObject openScreenFunc = new JSONObject();
            openScreenFunc.put("name", "open_screen");
            openScreenFunc.put("description", "Navigate to specific app screens");
            JSONObject openScreenParams = new JSONObject();
            openScreenParams.put("type", "object");
            openScreenParams.put("properties", new JSONObject()
                .put("screen", new JSONObject()
                    .put("type", "string")
                    .put("enum", new JSONArray()
                        .put("main")
                        .put("scan")
                        .put("fault_codes")
                        .put("live_data")
                        .put("settings"))
                    .put("description", "Screen to open"))
            );
            openScreenParams.put("required", new JSONArray().put("screen"));
            openScreenFunc.put("parameters", openScreenParams);
            toolList.add(new AgentApiClient.Tool("function", openScreenFunc));

        } catch (Exception e) {
            Log.e(TAG, "Failed to build tool schemas", e);
        }

        return toolList;
    }

    /**
     * Result of a tool call execution.
     */
    public static class ToolCallResult {
        public final String toolCallId;
        public final String output;
        public final boolean success;

        public ToolCallResult(String toolCallId, String output, boolean success) {
            this.toolCallId = toolCallId;
            this.output = output;
            this.success = success;
        }
    }
}
