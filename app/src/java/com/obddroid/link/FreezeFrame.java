package com.obddroid.link;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;

import java.util.Collections;
import java.util.List;

/** A snapshot of one freeze frame (spec 5.3, C10). */
public final class FreezeFrame {

    private final int frame;
    private final Dtc dtc;
    private final List<DecodedValue> values;
    private final long timestampMillis;

    FreezeFrame(int frame, Dtc dtc, List<DecodedValue> values, long timestampMillis) {
        this.frame = frame;
        this.dtc = dtc;
        this.values = Collections.unmodifiableList(values);
        this.timestampMillis = timestampMillis;
    }

    public int frame() {
        return frame;
    }

    /** The DTC that stored the frame; null means no frame is stored. */
    public Dtc dtc() {
        return dtc;
    }

    public boolean exists() {
        return dtc != null;
    }

    public List<DecodedValue> values() {
        return values;
    }

    /** {@link Clock} time when the snapshot finished. */
    public long timestampMillis() {
        return timestampMillis;
    }
}
