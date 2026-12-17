package com.obddroid.recording;

/** A recording file that cannot be read: not a recording, an unknown version or a damaged body. */
public final class RecordingFormatException extends Exception {

    public RecordingFormatException(String message) {
        super(message);
    }

    public RecordingFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
