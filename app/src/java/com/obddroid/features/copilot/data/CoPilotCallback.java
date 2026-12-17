package com.obddroid.features.copilot.data;

/**
 * Callback interface for CoPilot responses.
 */
public interface CoPilotCallback {

    void onResponse(String message);

    void onError(String errorMessage);

    /**
     * Ask the user, in the app's own dialog, whether a CoPilot tool may run (clearing DTCs).
     * Called on the CoPilot worker thread and blocks until the user answers.
     * The default says no, so a caller that cannot ask never clears anything.
     */
    default boolean confirmTool(String toolName, String message) {
        return false;
    }
}
