package com.obddroid.services;

import android.content.Intent;

import java.util.ArrayList;
import java.util.Arrays;

/** The broadcast the CSV recording service sends, for tests of what the screens make of it. */
public final class RecordingStatus extends Intent {

    private final int status;
    private final ArrayList<String> paths;

    /** @param paths the files of a recording that ended; none if it saved nothing */
    public RecordingStatus(int status, String... paths) {
        this.status = status;
        this.paths = paths.length == 0 ? null : new ArrayList<>(Arrays.asList(paths));
    }

    @Override
    public String getAction() {
        return CsvLoggingService.ACTION_STATUS_BROADCAST;
    }

    @Override
    public int getIntExtra(String name, int defaultValue) {
        return CsvLoggingService.EXTRA_STATUS.equals(name) ? status : defaultValue;
    }

    @Override
    public String getStringExtra(String name) {
        return CsvLoggingService.EXTRA_FILE_NAME.equals(name) && paths != null ? String.join(", ", paths) : null;
    }

    @Override
    public ArrayList<String> getStringArrayListExtra(String name) {
        return CsvLoggingService.EXTRA_FILE_PATHS.equals(name) ? paths : null;
    }
}
