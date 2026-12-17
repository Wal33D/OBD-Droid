package com.obddroid.features.copilot.data;

/**
 * Represents a UI message in the CoPilot chat interface.
 * This is separate from CoPilotMessage which is used internally for API communication.
 */
public class ChatMessage {

    private final String content;
    private final boolean isFromUser;
    private final long timestamp;
    private final boolean aiGenerated;
    private boolean reported;

    public ChatMessage(String content, boolean isFromUser, long timestamp) {
        this(content, isFromUser, timestamp, false);
    }

    /**
     * @param aiGenerated true for answers written by the model; only those can be reported.
     *                    App-written messages (welcome text, error notices) pass false.
     */
    public ChatMessage(String content, boolean isFromUser, long timestamp, boolean aiGenerated) {
        this.content = content;
        this.isFromUser = isFromUser;
        this.timestamp = timestamp;
        this.aiGenerated = aiGenerated && !isFromUser;
    }

    public static ChatMessage aiAnswer(String content, long timestamp) {
        return new ChatMessage(content, false, timestamp, true);
    }

    public String getContent() {
        return content;
    }

    public boolean isFromUser() {
        return isFromUser;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public boolean isAiGenerated() {
        return aiGenerated;
    }

    public boolean isReported() {
        return reported;
    }

    public void setReported(boolean reported) {
        this.reported = reported;
    }
}
