package com.obddroid.ui.valueviews;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Saves the visible chart as a PNG in the app's share folder and names what to share
 * (docs/ui-spec.md 3.5, 3.9; UI-CHART-05). The picture, the folder and the content URIs are
 * passed in, so the logic runs without Android. On a device the folder is
 * {@code AppFiles.exportsDir}, the URIs come from the app's FileProvider, and the screen turns the
 * {@link Shot} into a share intent with {@code AppFiles.shareIntent}.
 */
public final class ChartSnapshot {

    /** PNG files are shared as this type. */
    public static final String MIME_TYPE = "image/png";

    /** Writes the picture as PNG. */
    public interface Png {
        void writeTo(OutputStream out) throws IOException;
    }

    /** Gives the content URI another app may read a file through. */
    public interface ContentUris {
        String uriFor(File file);
    }

    /** A saved snapshot: the file, its content URI and type. */
    public static final class Shot {
        public final File file;
        public final String contentUri;
        public final String mimeType;

        Shot(File file, String contentUri) {
            this.file = file;
            this.contentUri = contentUri;
            this.mimeType = MIME_TYPE;
        }
    }

    private final File folder;
    private final ContentUris uris;

    /** @param folder the share folder; created if missing */
    public ChartSnapshot(File folder, ContentUris uris) {
        this.folder = folder;
        this.uris = uris;
    }

    /** The file name of a snapshot taken at a time: {@code chart-20261217-071500.png}. */
    public static String fileName(long epochMillis, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT);
        f.setTimeZone(zone);
        return "chart-" + f.format(new Date(epochMillis)) + ".png";
    }

    /**
     * Writes the picture. A snapshot taken in the same second as an earlier one gets a numbered
     * name rather than replacing it. A half-written file is removed.
     */
    public Shot save(Png png, long epochMillis, TimeZone zone) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("cannot create " + folder);
        }
        String name = fileName(epochMillis, zone);
        File file = new File(folder, name);
        for (int n = 2; file.exists(); n++) {
            file = new File(folder, name.replace(".png", "-" + n + ".png"));
        }
        boolean done = false;
        try (OutputStream out = new FileOutputStream(file)) {
            png.writeTo(out);
            done = true;
        } finally {
            if (!done) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        return new Shot(file, uris.uriFor(file));
    }
}
