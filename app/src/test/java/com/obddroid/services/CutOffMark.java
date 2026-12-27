package com.obddroid.services;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Leaves what a recording leaves that was cut off with the app, for tests of the app's start. */
public final class CutOffMark {

    private CutOffMark() {
    }

    /** From now on the driver is not told, but the files are added to {@code told}. */
    public static void leave(Context phone, File file, List<File> told) {
        CutOffRecording app = CutOffRecording.get(phone);
        app.notice = (context, files) -> told.addAll(files);
        // Recordings of other tests in this process
        app.begin(told);
        app.ended(told);

        CutOffRecording earlierProcess = new CutOffRecording(
                new File(phone.getApplicationContext().getNoBackupFilesDir(), CutOffRecording.FILE_NAME),
                ArrayList::new);
        earlierProcess.begin(file);
        earlierProcess.saved(file, Collections.singletonList(file));
    }
}
