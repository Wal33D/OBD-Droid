package com.obddroid.services;

/** Sets what the CSV recording service reports about itself, for tests of the screens. */
public final class RecordingSwitch {

    private RecordingSwitch() {
    }

    /** For a test that taps Start without a service behind it: the start is not waited for any more. */
    public static void forgetStart() {
        CsvLoggingService.CsvLoggingController.startIsOver();
    }

    public static void set(boolean recording) {
        CsvLoggingService.CsvLoggingState.setRecording(recording);
    }
}
