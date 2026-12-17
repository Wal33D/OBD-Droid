package com.obddroid.link.decode;

import java.util.Collections;
import java.util.List;

/** A Service 01/02 PID: its data length and its fields. */
public final class PidDefinition {

    private final int pid;
    private final int length;
    private final List<PidField> fields;

    PidDefinition(int pid, int length, List<PidField> fields) {
        this.pid = pid;
        this.length = length;
        this.fields = Collections.unmodifiableList(fields);
    }

    public int pid() {
        return pid;
    }

    /** Data bytes after {@code 41 pid}. */
    public int length() {
        return length;
    }

    public List<PidField> fields() {
        return fields;
    }

    /** The name of the first field, or of the PID when it has one field. */
    public String name() {
        return fields.get(0).name();
    }

    public PidField field(String key) {
        for (PidField f : fields) {
            if (f.key().equals(key)) {
                return f;
            }
        }
        return null;
    }
}
