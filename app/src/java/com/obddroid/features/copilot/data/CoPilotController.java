package com.obddroid.features.copilot.data;

import android.content.Context;

import androidx.annotation.Nullable;

import com.obddroid.features.copilot.CoPilotFeature;

/**
 * Entry point for CoPilot conversations using OpenAI Agent API.
 * Provides VIN-based persistent conversations with tool calling support.
 */
public final class CoPilotController {

    private static CoPilotController instance;

    public static synchronized CoPilotController getInstance() {
        if (instance == null) {
            instance = new CoPilotController();
        }
        return instance;
    }

    private Context appContext;
    private AgentCoPilotController agentController;

    private CoPilotController() {
    }

    public synchronized void initialize(Context context) {
        // A build without CoPilot never starts the agent; startSession then returns at once.
        if (appContext != null || !CoPilotFeature.isBuilt()) {
            return;
        }
        appContext = context.getApplicationContext();
        agentController = AgentCoPilotController.getInstance();
        agentController.initialize(appContext);
    }

    /** An adapter connected: CoPilot now talks about the car on it. Makes no call to OpenAI. */
    public synchronized void startSession(@Nullable String adapterName) {
        if (appContext == null) {
            return;
        }
        if (!CoPilotSettings.isEnabled(appContext)) {
            return;
        }

        // Nothing is sent here: the conversation is made with the first message (obd-nxuk)
        agentController.startSession(adapterName);
    }

    public synchronized void endSession(String reason) {
        if (agentController != null) {
            agentController.endSession();
        }
    }

    public void sendUserMessage(String message, CoPilotCallback callback) {
        agentController.sendUserMessage(message, callback);
    }
}
