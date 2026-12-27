package com.obddroid.utils;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Puts an SQLite file in place whole or not at all: it is written beside the old one and renamed only
 * when it is complete, so a full disk or a killed app leaves the old file as it was.
 */
final class DatabaseFile {

    /** Where a copy of the database comes from. */
    interface Source {
        InputStream open() throws IOException;
    }

    private static final byte[] MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER_LENGTH = 100;

    private DatabaseFile() {
    }

    /**
     * Copies the database if there is none, or only a part of one.
     *
     * @return true if it was copied
     */
    static synchronized boolean ensure(File file, Source source) throws IOException {
        if (isComplete(file)) {
            temporary(file).delete(); // of a copy that was cut off
            return false;
        }
        write(file, source);
        return true;
    }

    /** Replaces the file, or throws and leaves it untouched. */
    static synchronized void write(File file, Source source) throws IOException {
        File folder = file.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Cannot create the database folder");
        }
        File temporary = temporary(file);
        try {
            try (InputStream input = source.open(); FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[64 * 1024];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    output.write(buffer, 0, length);
                }
                output.getFD().sync();
            }
            if (!isComplete(temporary)) {
                throw new IOException("The database copy is incomplete: " + temporary.length() + " bytes");
            }
            if (!temporary.renameTo(file)) {
                throw new IOException("Cannot put the database copy in place");
            }
        } finally {
            temporary.delete();
        }
    }

    private static File temporary(File file) {
        return new File(file.getPath() + ".new");
    }

    /** Whether this is an SQLite file that is at least as long as its own header says. */
    static boolean isComplete(File file) {
        byte[] header = new byte[HEADER_LENGTH];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            in.readFully(header);
        } catch (IOException e) {
            return false;
        }
        if (!Arrays.equals(MAGIC, Arrays.copyOf(header, MAGIC.length))) {
            return false;
        }
        ByteBuffer fields = ByteBuffer.wrap(header);
        long pageSize = fields.getShort(16) & 0xffff;
        if (pageSize == 1) {
            pageSize = 65536;
        }
        long pages = fields.getInt(28) & 0xffffffffL;
        // The page count holds only if the last writer kept it up to date (SQLite file format, 1.3.7)
        boolean pagesKnown = pages > 0 && fields.getInt(24) == fields.getInt(92);
        return !pagesKnown || file.length() >= pageSize * pages;
    }
}
