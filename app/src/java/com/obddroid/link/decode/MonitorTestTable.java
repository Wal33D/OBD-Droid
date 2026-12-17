package com.obddroid.link.decode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * OBD-Droid's own tables for Services 06 and 08 (spec 5, C11), loaded from data:
 * {@code j1979-uas.tsv} for the unit-and-scaling IDs and {@code j1979-test-ids.tsv} for the
 * names of OBDMIDs and TIDs, both under {@code com/obddroid/link/} on the class path. Adding a
 * scaling or a name is a data change.
 */
public final class MonitorTestTable {

    public static final String UAS_RESOURCE = "/com/obddroid/link/j1979-uas.tsv";
    public static final String IDS_RESOURCE = "/com/obddroid/link/j1979-test-ids.tsv";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static volatile MonitorTestTable standard;

    private final Map<Integer, UnitAndScaling> scalings;
    private final Map<String, Map<Integer, String>> names;

    private MonitorTestTable(Map<Integer, UnitAndScaling> scalings, Map<String, Map<Integer, String>> names) {
        this.scalings = Collections.unmodifiableMap(scalings);
        this.names = names;
    }

    /**
     * The tables shipped with the app, loaded once from the class path.
     *
     * @throws IllegalStateException if the resources are missing or malformed
     */
    public static MonitorTestTable standard() {
        MonitorTestTable t = standard;
        if (t == null) {
            synchronized (MonitorTestTable.class) {
                t = standard;
                if (t == null) {
                    InputStream uas = MonitorTestTable.class.getResourceAsStream(UAS_RESOURCE);
                    InputStream ids = MonitorTestTable.class.getResourceAsStream(IDS_RESOURCE);
                    if (uas == null || ids == null) {
                        closeQuietly(uas);
                        closeQuietly(ids);
                        throw new IllegalStateException("Service 06/08 table resources not on the class path");
                    }
                    try {
                        t = parse(new InputStreamReader(uas, UTF8), new InputStreamReader(ids, UTF8));
                    } catch (IOException e) {
                        throw new IllegalStateException("cannot read the Service 06/08 tables", e);
                    } finally {
                        closeQuietly(uas);
                        closeQuietly(ids);
                    }
                    standard = t;
                }
            }
        }
        return t;
    }

    /** Parses the tables from their two text files (format in the files' header comments). */
    public static MonitorTestTable parse(Reader uasRows, Reader idRows) throws IOException {
        Map<Integer, UnitAndScaling> scalings = new HashMap<>();
        int lineNo = 0;
        boolean header = true;
        BufferedReader in = new BufferedReader(uasRows);
        for (String line; (line = in.readLine()) != null; ) {
            lineNo++;
            if (line.trim().isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (header) {
                header = false;
                continue;
            }
            String[] c = line.split("\t", -1);
            if (c.length != 7) {
                throw new IOException("j1979-uas.tsv line " + lineNo + ": expected 7 columns, found " + c.length);
            }
            try {
                int id = Integer.parseInt(c[0], 16);
                if (id < 0 || id > 0xFF) {
                    throw new IOException("j1979-uas.tsv line " + lineNo + ": UASID out of range");
                }
                if (!"u".equals(c[1]) && !"s".equals(c[1])) {
                    throw new IOException("j1979-uas.tsv line " + lineNo + ": sign must be u or s");
                }
                UnitAndScaling u = new UnitAndScaling(id, "s".equals(c[1]), Double.parseDouble(c[2]),
                        Double.parseDouble(c[3]), "-".equals(c[4]) ? "" : c[4], Integer.parseInt(c[5]), c[6]);
                if (scalings.put(id, u) != null) {
                    throw new IOException("j1979-uas.tsv line " + lineNo + ": duplicate UASID " + c[0]);
                }
            } catch (NumberFormatException e) {
                throw new IOException("j1979-uas.tsv line " + lineNo + ": " + e.getMessage(), e);
            }
        }

        Map<String, Map<Integer, String>> names = new HashMap<>();
        lineNo = 0;
        header = true;
        in = new BufferedReader(idRows);
        for (String line; (line = in.readLine()) != null; ) {
            lineNo++;
            if (line.trim().isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (header) {
                header = false;
                continue;
            }
            String[] c = line.split("\t", -1);
            if (c.length != 3) {
                throw new IOException("j1979-test-ids.tsv line " + lineNo + ": expected 3 columns");
            }
            if (!c[0].equals("mid06") && !c[0].equals("tid06") && !c[0].equals("tid08")) {
                throw new IOException("j1979-test-ids.tsv line " + lineNo + ": unknown kind " + c[0]);
            }
            Map<Integer, String> set = names.get(c[0]);
            if (set == null) {
                set = new HashMap<>();
                names.put(c[0], set);
            }
            try {
                int number = Integer.parseInt(c[1], 16);
                if (number % 0x20 == 0) {
                    throw new IOException("j1979-test-ids.tsv line " + lineNo + ": " + c[1] + " is a bitmap number");
                }
                if (set.put(number, c[2]) != null) {
                    throw new IOException("j1979-test-ids.tsv line " + lineNo + ": duplicate " + c[0] + " " + c[1]);
                }
            } catch (NumberFormatException e) {
                throw new IOException("j1979-test-ids.tsv line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        return new MonitorTestTable(scalings, names);
    }

    /** The scaling of a Service 06 unit-and-scaling ID, or null if the table does not list it. */
    public UnitAndScaling scaling(int uasId) {
        return scalings.get(uasId);
    }

    /** The name of a Service 06 OBDMID (CAN), or {@code "MID xx"}. */
    public String midName(int mid) {
        return name("mid06", mid, "MID ");
    }

    /**
     * The name of a Service 06 test ID. TIDs 80–FE are manufacturer-defined [J1979-DA] and show
     * as {@code "manufacturer test xx"}; other unlisted TIDs as {@code "TID xx"}.
     */
    public String testName(int tid) {
        return name("tid06", tid, tid >= 0x80 && tid <= 0xFE ? "manufacturer test " : "TID ");
    }

    /** The name of a Service 08 test ID, or {@code "TID xx"}. */
    public String controlTestName(int tid) {
        return name("tid08", tid, "TID ");
    }

    private String name(String kind, int number, String fallbackPrefix) {
        Map<Integer, String> set = names.get(kind);
        String name = set == null ? null : set.get(number);
        return name != null ? name : fallbackPrefix + String.format(Locale.ROOT, "%02X", number);
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
