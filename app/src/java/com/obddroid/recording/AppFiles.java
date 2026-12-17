package com.obddroid.recording;

import android.net.Uri;
import android.content.Intent;
import android.content.ClipData;
import android.content.Context;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Where recordings and exports live, and how they are shared (docs/ui-spec.md 3.9).
 *
 * <p>Files go in the app's own storage ({@code files/recordings}, {@code files/exports}); no
 * storage permission is needed. They leave the app only as content URIs from the app's
 * {@link FileProvider}, whose paths are {@code res/xml/obddroid_file_paths.xml}. That file also
 * covers the folders OBD-Droid's other features already share from, so the manifest's provider
 * can point at it in place of the old paths file.
 */
public final class AppFiles {

    /** Folder under the app's files directory for recordings. */
    public static final String RECORDINGS_DIR = "recordings";
    /** Folder under the app's files directory for CSV exports. */
    public static final String EXPORTS_DIR = "exports";
    /** File name ending of a recording ({@link RecordingFile}). */
    public static final String RECORDING_EXTENSION = ".obdrec";
    /** File name ending of a CSV export. */
    public static final String CSV_EXTENSION = ".csv";
    /** MIME type a recording is shared as: its body is JSON. */
    public static final String RECORDING_MIME_TYPE = "application/json";
    public static final String CSV_MIME_TYPE = "text/csv";
    /** Suffix of the provider authority after the application id, as in the manifest. */
    public static final String AUTHORITY_SUFFIX = ".provider";

    private AppFiles() {
    }

    /** The app's {@link FileProvider} authority. */
    public static String authority(Context context) {
        return context.getPackageName() + AUTHORITY_SUFFIX;
    }

    /** The recordings folder, created if missing. */
    public static File recordingsDir(Context context) throws IOException {
        return dir(new File(context.getFilesDir(), RECORDINGS_DIR));
    }

    /** The exports folder, created if missing. */
    public static File exportsDir(Context context) throws IOException {
        return dir(new File(context.getFilesDir(), EXPORTS_DIR));
    }

    /** A new recording file name for a start time: {@code recording-20261217-071500.obdrec}. */
    public static String recordingFileName(long epochMillis, TimeZone zone) {
        return "recording-" + stamp(epochMillis, zone) + RECORDING_EXTENSION;
    }

    /** A new CSV file name for a start time: {@code values-20261217-071500.csv}. */
    public static String csvFileName(long epochMillis, TimeZone zone) {
        return "values-" + stamp(epochMillis, zone) + CSV_EXTENSION;
    }

    /** A content URI for a file in one of the shared folders. */
    public static Uri contentUri(Context context, File file) {
        return FileProvider.getUriForFile(context, authority(context), file);
    }

    /**
     * An intent that offers a file to other apps, with read access granted to the receiver.
     *
     * @param title the chooser title, for example {@code R.string.export_csv_share_title}
     */
    public static Intent shareIntent(Context context, File file, String mimeType, CharSequence title) {
        Uri uri = contentUri(context, file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mimeType);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri(file.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static String stamp(long epochMillis, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT);
        f.setTimeZone(zone);
        return f.format(new Date(epochMillis));
    }

    private static File dir(File d) throws IOException {
        if (!d.isDirectory() && !d.mkdirs()) {
            throw new IOException("cannot create " + d);
        }
        return d;
    }
}
