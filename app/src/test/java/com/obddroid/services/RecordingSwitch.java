package com.obddroid.services;

/** Sets what the CSV recording service reports about itself, for tests of the screens. */
public final class RecordingSwitch {

    private RecordingSwitch() {
    }

    public static void set(boolean recording) {
        CsvLoggingService.CsvLoggingState.setRecording(recording);
    }
}
