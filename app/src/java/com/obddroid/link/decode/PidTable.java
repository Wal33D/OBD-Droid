package com.obddroid.link.decode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * OBD-Droid's own Service 01/02 PID table, loaded from data (spec 6.2): {@code j1979-pids.tsv}
 * for formulas and units and {@code j1979-enums.tsv} for enumerated labels, both under
 * {@code com/obddroid/link/} on the class path. Adding a PID is a data change.
 */
public final class PidTable {

    public static final String PIDS_RESOURCE = "/com/obddroid/link/j1979-pids.tsv";
    public static final String ENUMS_RESOURCE = "/com/obddroid/link/j1979-enums.tsv";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static volatile PidTable standard;

    private final Map<Integer, PidDefinition> definitions;
    private final Map<String, Map<Integer, String>> enums;

    private PidTable(Map<Integer, PidDefinition> definitions, Map<String, Map<Integer, String>> enums) {
        this.definitions = Collections.unmodifiableMap(definitions);
        this.enums = enums;
    }

    /**
     * The table shipped with the app, loaded once from the class path.
     *
     * @throws IllegalStateException if the resources are missing or malformed
     */
    public static PidTable standard() {
        PidTable t = standard;
        if (t == null) {
            synchronized (PidTable.class) {
                t = standard;
                if (t == null) {
                    InputStream pids = PidTable.class.getResourceAsStream(PIDS_RESOURCE);
                    InputStream labels = PidTable.class.getResourceAsStream(ENUMS_RESOURCE);
                    if (pids == null || labels == null) {
                        throw new IllegalStateException("PID table resources not on the class path");
                    }
                    try {
                        t = parse(new InputStreamReader(pids, UTF8), new InputStreamReader(labels, UTF8));
                    } catch (IOException e) {
                        throw new IllegalStateException("cannot read the PID table", e);
                    } finally {
                        closeQuietly(pids);
                        closeQuietly(labels);
                    }
                    standard = t;
                }
            }
        }
        return t;
    }

    /** Parses a table from its two text files (format in the files' header comments). */
    public static PidTable parse(Reader pidRows, Reader enumRows) throws IOException {
        Map<Integer, List<PidField>> fields = new TreeMap<>();
        Map<Integer, Integer> lengths = new HashMap<>();
        int lineNo = 0;
        boolean header = true;
        BufferedReader in = new BufferedReader(pidRows);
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
            if (c.length != 14) {
                throw new IOException("j1979-pids.tsv line " + lineNo + ": expected 14 columns, found " + c.length);
            }
            try {
                int pid = Integer.parseInt(c[0], 16);
                int pidLength = Integer.parseInt(c[1]);
                String kindText = c[3];
                String enumSet = null;
                PidField.Kind kind;
                if (kindText.startsWith("enum:")) {
                    kind = PidField.Kind.ENUM;
                    enumSet = kindText.substring(5);
                } else {
                    kind = PidField.Kind.valueOf(kindText.toUpperCase(Locale.ROOT));
                }
                int offset = Integer.parseInt(c[4]);
                int length = Integer.parseInt(c[5]);
                if (offset < 0 || length < 1 || offset + length > pidLength) {
                    throw new IOException("j1979-pids.tsv line " + lineNo + ": field outside the PID's bytes");
                }
                Integer known = lengths.get(pid);
                if (known != null && known != pidLength) {
                    throw new IOException("j1979-pids.tsv line " + lineNo + ": PID length differs from earlier rows");
                }
                lengths.put(pid, pidLength);
                PidField f = new PidField(pid, pidLength, c[2], kind, enumSet, offset, length,
                        "s".equals(c[6]), Double.parseDouble(c[7]), Double.parseDouble(c[8]),
                        Double.parseDouble(c[9]), "-".equals(c[10]) ? "" : c[10], Integer.parseInt(c[11]),
                        "-".equals(c[12]) ? -1L : Long.parseLong(c[12], 16), c[13]);
                List<PidField> list = fields.get(pid);
                if (list == null) {
                    list = new ArrayList<>();
                    fields.put(pid, list);
                }
                for (PidField other : list) {
                    if (other.key().equals(f.key())) {
                        throw new IOException("j1979-pids.tsv line " + lineNo + ": duplicate field " + f.key());
                    }
                }
                list.add(f);
            } catch (IllegalArgumentException e) {
                throw new IOException("j1979-pids.tsv line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        Map<Integer, PidDefinition> defs = new TreeMap<>();
        for (Map.Entry<Integer, List<PidField>> e : fields.entrySet()) {
            defs.put(e.getKey(), new PidDefinition(e.getKey(), lengths.get(e.getKey()), e.getValue()));
        }

        Map<String, Map<Integer, String>> labels = new HashMap<>();
        header = true;
        lineNo = 0;
        in = new BufferedReader(enumRows);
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
                throw new IOException("j1979-enums.tsv line " + lineNo + ": expected 3 columns");
            }
            Map<Integer, String> set = labels.get(c[0]);
            if (set == null) {
                set = new HashMap<>();
                labels.put(c[0], set);
            }
            try {
                set.put(Integer.parseInt(c[1], 16), c[2]);
            } catch (NumberFormatException e) {
                throw new IOException("j1979-enums.tsv line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        return new PidTable(defs, labels);
    }

    /** The definition of a PID, or null if the table does not list it (decode as raw hex). */
    public PidDefinition definition(int pid) {
        return definitions.get(pid);
    }

    /** Data length of a PID, or -1 if unknown. */
    public int dataLength(int pid) {
        PidDefinition d = definitions.get(pid);
        return d == null ? -1 : d.length();
    }

    /** Every PID in the table, ascending. */
    public List<Integer> pids() {
        return new ArrayList<>(definitions.keySet());
    }

    /** The label of an enumerated value, or {@code "code xx"} when the set has no such value. */
    public String enumLabel(String set, int value) {
        Map<Integer, String> labels = enums.get(set);
        String label = labels == null ? null : labels.get(value);
        if (label == null) {
            String hex = Integer.toHexString(value).toUpperCase(Locale.ROOT);
            return "code " + (hex.length() == 1 ? "0" + hex : hex);
        }
        return label;
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
