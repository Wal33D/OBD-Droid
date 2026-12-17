package com.obddroid.features.copilot.data.tools;

/**
 * The user's own answer, given in the app, before a tool that needs confirmation runs
 * (clearing DTCs). The model's arguments never stand in for it.
 */
public interface ToolConfirmation {

    /**
     * Ask the user and wait for the answer. Called on the CoPilot worker thread.
     *
     * @param toolName the tool about to run
     * @param message the tool's own confirmation text, to show the user
     * @return true only when the user confirmed; any other way out is a no
     */
    boolean confirm(String toolName, String message);
}
