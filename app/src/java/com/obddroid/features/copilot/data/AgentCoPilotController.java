package com.obddroid.features.copilot.data;

import com.obddroid.utils.VinMask;
import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import com.obddroid.connection.LinkService;
import com.obddroid.features.copilot.data.CoPilotCallback;
import com.obddroid.features.copilot.data.tools.AgentToolExecutor;
import com.obddroid.features.copilot.data.tools.ToolConfirmation;
import com.obddroid.scan.ScanResultsManager;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.DebugLog;
import com.obddroid.utils.VehicleData;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * CoPilot controller on the OpenAI Responses API.
 *
 * - One OpenAI conversation per vehicle holds the history (survives app restarts). It is made
 *   with the first message, never on connect, and nothing is sent until CoPilot is on and its
 *   privacy dialog was accepted (obd-nxuk)
 * - Each user message is one response; function calls are run here and their outputs
 *   sent back in the same conversation until the model answers in text
 * - The latest scan report is uploaded with the user's next message and attached as an
 *   input_file, only when CoPilot is on and its privacy dialog was accepted (obd-jln.6), and only
 *   when it is certainly of the connected car (obd-vgb2, obd-dw35, VehicleScans); the
 *   file is recorded against the conversation and deleted with it
 * - VIN-based conversation resumption
 */
public class AgentCoPilotController {

    private static final String TAG = "AgentCoPilotController";
    /** Rounds of tool calls allowed for one user message before the model must answer. */
    private static final int MAX_TOOL_ROUNDS = 8;
    private static final String ASSISTANT_INSTRUCTIONS =
        "You are an expert automotive diagnostic AI assistant integrated into the OBD-Droid app. " +
        "You help users diagnose vehicle issues, interpret scan data, and provide repair guidance.\n\n" +
        "Core Capabilities:\n" +
        "- Run comprehensive OBD scans using run_full_scan\n" +
        "- Retrieve and analyze scan results using get_scan_results\n" +
        "- Provide AI-powered diagnostic analysis using analyze_dtcs\n" +
        "- Export scan reports using export_report\n" +
        "- Clear fault codes using clear_fault_codes (the app asks the user to confirm; if they decline, nothing is cleared)\n" +
        "- Navigate app screens using open_screen\n\n" +
        "Guidelines:\n" +
        "- Be concise and practical - users need quick, actionable advice\n" +
        "- Always explain technical terms in simple language\n" +
        "- Prioritize safety - warn about risks and recommend professional help when appropriate\n" +
        "- Use tools proactively - if a user asks about fault codes, offer to run a scan\n" +
        "- Reference specific PIDs, DTCs, and data from scans when providing diagnoses\n" +
        "- Scan data is only of the connected car; if a tool has none, say so and never use another car's results\n" +
        "- Never guess - if you need scan data, use the tools to get it";

    private static AgentCoPilotController instance;

    public static synchronized AgentCoPilotController getInstance() {
        if (instance == null) {
            instance = new AgentCoPilotController();
        }
        return instance;
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "agent-copilot-worker");
        thread.setDaemon(true);
        return thread;
    });

    private Context appContext;
    private AgentApiClient apiClient;
    private AgentThreadManager threadManager;
    private ScanResultsManager scans;
    /** Names the open adapter connection, or gives null. */
    private Supplier<String> connection = () -> LinkService.get().connectionId();

    /** The time a session begins; a test sets its own. */
    LongSupplier clock = System::currentTimeMillis;
    /** How many sessions began in this process. */
    private int sessionsBegun;

    private volatile Session session;

    /** What the user's messages are about, from a connect or an opened conversation until the end. */
    private static final class Session {
        /** Key of the conversation the user opened from the history; null to follow the connected car. */
        final String openedKey;
        final JSONObject openedMetadata;
        final String adapterName;
        /** The adapter connection open when the session began, or null. */
        final String connectionId;
        /** Key for a car whose VIN is not known; no other session has it. */
        final String keyWithoutVin;

        // The conversation of the last message; used on the worker thread only
        String conversationKey;
        String conversationId;

        Session(String openedKey, JSONObject openedMetadata, String adapterName,
                String connectionId, String keyWithoutVin) {
            this.openedKey = openedKey;
            this.openedMetadata = openedMetadata;
            this.adapterName = adapterName;
            this.connectionId = connectionId;
            this.keyWithoutVin = keyWithoutVin;
        }

        /** The conversation a message goes to, given the connected car's VIN (null if not known). */
        String keyFor(@Nullable String connectedVin) {
            if (openedKey != null) {
                return openedKey;
            }
            if (connectedVin != null && !connectedVin.isEmpty()) {
                return connectedVin;
            }
            return conversationKey != null ? conversationKey : keyWithoutVin;
        }

        /**
         * Whether the conversation of the message is about the connected car. Without a VIN that is
         * certain only for a session that began on the connection open now, not for an opened one.
         */
        boolean isAbout(@Nullable String connectedVin, @Nullable String openConnection) {
            return connectedVin != null
                ? conversationKey.equals(connectedVin)
                : openedKey == null && openConnection != null && openConnection.equals(connectionId);
        }
    }

    private AgentCoPilotController() {
    }

    /** For tests: a controller on the given client, scan store and adapter connection. */
    AgentCoPilotController(Context context, AgentApiClient apiClient, ScanResultsManager scans,
                           Supplier<String> connection) {
        this.appContext = context;
        this.apiClient = apiClient;
        this.threadManager = new AgentThreadManager(context, apiClient);
        this.scans = scans;
        this.connection = connection;
    }

    public synchronized void initialize(Context context) {
        if (appContext != null) {
            return;
        }
        appContext = context.getApplicationContext();
        apiClient = new AgentApiClient(appContext);
        threadManager = new AgentThreadManager(appContext);
        scans = ScanResultsManager.getInstance(appContext);
    }

    /**
     * An adapter connected. Messages go to the conversation of the car on it, which is looked up when
     * a message is sent: the VIN is not read yet on connect. Makes no call to OpenAI.
     */
    public synchronized void startSession(@Nullable String adapterName) {
        begin(new Session(null, null, adapterName, connection.get(), newKeyWithoutVin()));
    }

    /** The user opened a stored conversation; messages go there. Makes no call to OpenAI. */
    public synchronized void startSession(String conversationKey, JSONObject vehicleMetadata) {
        begin(new Session(conversationKey, vehicleMetadata, null, connection.get(), newKeyWithoutVin()));
    }

    /**
     * The time tells sessions of different runs of the app apart, the count those begun in the same
     * millisecond. Earlier versions stored the time alone.
     */
    private String newKeyWithoutVin() {
        sessionsBegun++;
        return "session_" + clock.getAsLong() + "_" + sessionsBegun;
    }

    private void begin(Session started) {
        if (appContext == null) {
            Log.w(TAG, "Controller not initialized");
            return;
        }
        session = started;
    }

    public synchronized void endSession() {
        Log.i(TAG, "Ending session");
        session = null;
    }

    public void sendUserMessage(String message, CoPilotCallback callback) {
        if (appContext == null) {
            callback.onError("CoPilot not initialized");
            return;
        }

        // The car as it is when the user sends the message
        Session current = session;
        String reportedVin = VehicleManager.getInstance().getCurrentVIN();
        // The filler of a blank control unit names no car, so it names no conversation either
        String connectedVin = VehicleScans.isKnown(reportedVin) ? reportedVin : null;
        String openConnection = connection.get();
        VehicleData connectedCar = VehicleManager.getInstance().getCurrentVehicleData();

        executor.execute(() -> {
            if (!CoPilotConsent.allowsSending(appContext)) {
                callback.onError("CoPilot is off, or its privacy notice was not accepted. Nothing was sent.");
                return;
            }
            if (current == null) {
                callback.onError("No active session. Connect to a vehicle first.");
                return;
            }
            try {
                DebugLog.d(TAG, "User message: " + message);
                openConversation(current, connectedVin, connectedCar);
                // Scans of the connected car go only into that car's own conversation
                boolean ownConversation = current.isAbout(connectedVin, openConnection);
                VehicleScans vehicleScans = new VehicleScans(scans, ownConversation ? connectedVin : null,
                    ownConversation ? openConnection : null, CoPilotConsent.allowsScanUpload(appContext));
                String answer = runTurn(current.conversationId, current.conversationKey, vehicleScans, message,
                    callback::confirmTool);
                DebugLog.d(TAG, "Assistant response: " + answer.substring(0, Math.min(100, answer.length())));
                callback.onResponse(answer);
            } catch (Exception e) {
                Log.e(TAG, "Error sending message", e);
                callback.onError("Failed to send message: " + e.getMessage());
            }
        });
    }

    /** Finds or creates the conversation for a message; the next messages of the session reuse it. */
    private void openConversation(Session current, @Nullable String connectedVin,
                                  @Nullable VehicleData connectedCar) throws Exception {
        String key = current.keyFor(connectedVin);
        // A conversation deleted in the meantime is no longer stored and is not used again
        if (key.equals(current.conversationKey) && current.conversationId != null
            && current.conversationId.equals(threadManager.getThreadIdForVin(key))) {
            return;
        }
        JSONObject metadata = current.openedKey != null
            ? current.openedMetadata
            : buildVehicleMetadata(connectedCar, current.adapterName);
        current.conversationId = threadManager.getOrCreateThread(key, metadata);
        current.conversationKey = key;
        Log.i(TAG, "Using conversation " + current.conversationId + " for VIN " + VinMask.mask(key));
    }

    private static JSONObject buildVehicleMetadata(@Nullable VehicleData vehicleData,
                                                    @Nullable String adapterName) {
        JSONObject metadata = new JSONObject();
        try {
            if (vehicleData != null) {
                if (vehicleData.make != null) metadata.put("make", vehicleData.make);
                if (vehicleData.model != null) metadata.put("model", vehicleData.model);
                if (vehicleData.modelYear != null) metadata.put("year", vehicleData.modelYear);
                if (vehicleData.bodyClass != null) metadata.put("bodyClass", vehicleData.bodyClass);
                if (VehicleData.known(vehicleData.engineCylinders) != null) metadata.put("cylinders", vehicleData.engineCylinders);
                if (vehicleData.displacementL != null) metadata.put("displacement", vehicleData.displacementL);
                if (vehicleData.fuelTypePrimary != null) metadata.put("fuelType", vehicleData.fuelTypePrimary);
            }
            if (adapterName != null) {
                metadata.put("adapter", adapterName);
            }
        } catch (JSONException e) {
            // Ignore metadata errors
        }
        return metadata;
    }

    /**
     * One user message: a response, then rounds of tool calls until the model answers in text.
     * Every function call gets an output (an error or "not run" when the tool cannot run), so
     * the conversation is left without an unanswered call unless a request itself fails.
     */
    private String runTurn(String conversationId, String vin, VehicleScans vehicleScans, String message,
                           ToolConfirmation confirmation) throws Exception {
        AgentToolExecutor toolExecutor = new AgentToolExecutor(appContext, vehicleScans);
        List<AgentApiClient.Tool> tools = toolExecutor.getToolSchemas();

        ScanResultsManager.ScanSummary scan = vehicleScans.pendingAttachment();
        String fileId = scan != null ? uploadScan(scan, vin) : null;
        JSONArray input = new JSONArray().put(AgentApiClient.userMessage(message, fileId));

        AgentApiClient.Response response =
            apiClient.createResponse(conversationId, ASSISTANT_INSTRUCTIONS, tools, input);
        if (fileId != null) {
            // The file is in the conversation now
            scans.markFileAttached(scan.scanId);
            Log.i(TAG, "Attached scan file to conversation: " + fileId);
        }

        for (int round = 0; response.isCompleted(); round++) {
            List<AgentApiClient.FunctionCall> calls = response.functionCalls();
            if (calls.isEmpty()) {
                break;
            }
            boolean lastRound = round >= MAX_TOOL_ROUNDS;
            List<AgentToolExecutor.ToolCallResult> results = lastRound
                ? notRun(calls)
                : toolExecutor.executeToolCalls(calls, confirmation);

            JSONArray outputs = new JSONArray();
            for (AgentToolExecutor.ToolCallResult result : results) {
                outputs.put(new AgentApiClient.ToolOutput(result.toolCallId, result.output).toJson());
            }
            // Without tools on the last round the model has to answer in text
            response = apiClient.createResponse(conversationId, ASSISTANT_INSTRUCTIONS,
                lastRound ? null : tools, outputs);
        }

        if (!response.isCompleted()) {
            throw new Exception(response.failureDescription());
        }
        String answer = response.outputText();
        if (TextUtils.isEmpty(answer)) {
            throw new Exception("No response from assistant");
        }
        return answer;
    }

    private static List<AgentToolExecutor.ToolCallResult> notRun(List<AgentApiClient.FunctionCall> calls) {
        List<AgentToolExecutor.ToolCallResult> results = new ArrayList<>();
        for (AgentApiClient.FunctionCall call : calls) {
            results.add(new AgentToolExecutor.ToolCallResult(call.callId,
                "Not run: too many tool calls for one message. Answer with what you have.", false));
        }
        return results;
    }

    /**
     * Upload a scan's JSON report, or reuse an upload from an older version, and record the file
     * against the vehicle's conversation so deleting the conversation deletes it. Null if the
     * report cannot be uploaded; the message then goes without it.
     */
    private String uploadScan(ScanResultsManager.ScanSummary scan, String vin) {
        String fileId = scan.fileId;
        if (fileId == null || fileId.isEmpty()) {
            java.io.File json = scans.getReportJsonFile(scan.scanId);
            if (json == null) {
                Log.w(TAG, "No scan_report.json to upload for scan " + scan.scanId);
                return null;
            }
            try {
                fileId = apiClient.uploadFile(json, AgentApiClient.FILE_PURPOSE_USER_DATA);
            } catch (Exception e) {
                Log.e(TAG, "Failed to upload scan " + scan.scanId, e);
                return null;
            }
            scans.recordUploadedFile(scan.scanId, fileId);
            Log.i(TAG, "Uploaded scan " + scan.scanId + ": file_id=" + fileId);
        }
        threadManager.recordFile(vin, fileId);
        return fileId;
    }

    /**
     * Delete the conversation thread for a specific VIN.
     * Use for privacy/"forget me" functionality.
     */
    public void deleteConversation(String vin) {
        executor.execute(() -> {
            try {
                threadManager.deleteThread(vin);
                Log.i(TAG, "Deleted conversation for VIN: " + VinMask.mask(vin));
            } catch (Exception e) {
                Log.e(TAG, "Failed to delete conversation", e);
            }
        });
    }

    /**
     * Delete all conversation threads.
     * Use for "Delete All My Data" privacy option.
     */
    public void deleteAllConversations() {
        executor.execute(() -> {
            boolean allDeleted = threadManager.deleteAllThreads();
            Log.i(TAG, "Deleted all conversations and uploaded files, all deleted: " + allDeleted);
        });
    }
}
