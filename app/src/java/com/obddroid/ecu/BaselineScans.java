package com.obddroid.ecu;

import java.util.Collections;
import java.util.List;

/** The saved scans of one car, offered as the baseline of a comparison. Without a VIN there are none. */
public final class BaselineScans {
    private final String vin;
    private final EcuScanHistoryManager history;

    /** @param vin the car, or null if it is not known */
    public BaselineScans(String vin, EcuScanHistoryManager history) {
        this.vin = vin == null || vin.isEmpty() ? null : vin;
        this.history = history;
    }

    public String vin() {
        return vin;
    }

    /** Newest first. */
    public List<EcuScan> list() {
        return vin == null ? Collections.emptyList() : history.getScansForVin(vin);
    }

    /** Deletes the saved scans of this car only. */
    public void clear() {
        if (vin != null) {
            history.clearScansForVin(vin);
        }
    }
}
