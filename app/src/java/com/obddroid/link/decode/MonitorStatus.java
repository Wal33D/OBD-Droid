package com.obddroid.link.decode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Readiness monitors from PID 01 (since DTCs cleared) or PID 41 (this drive cycle)
 * [SAE J1979-DA PID 01 and 41; spec 6.2].
 *
 * <p>Byte A: bit 7 = MIL, bits 6–0 = emission DTC count (PID 01 only; reserved in PID 41).
 * Byte B: bit 3 = compression ignition; bits 0–2 = misfire, fuel system, components
 * supported; bits 4–6 = the same three incomplete. Byte C = supported and byte D = incomplete
 * for the eight monitors that depend on the ignition type.
 */
public final class MonitorStatus {

    private static final String[] CONTINUOUS = {"misfire", "fuel system", "components"};
    private static final String[] SPARK = {
        "catalyst", "heated catalyst", "EVAP system", "secondary air system",
        null, "O2 sensor", "O2 sensor heater", "EGR/VVT system"};
    private static final String[] COMPRESSION = {
        "NMHC catalyst", "NOx/SCR aftertreatment", null, "boost pressure",
        null, "exhaust gas sensor", "PM filter", "EGR/VVT system"};

    /** One monitor. {@code complete} is meaningful only when {@code supported}. */
    public static final class Monitor {
        public final String name;
        public final boolean supported;
        public final boolean complete;

        Monitor(String name, boolean supported, boolean complete) {
            this.name = name;
            this.supported = supported;
            this.complete = complete;
        }

        @Override
        public String toString() {
            return name + (supported ? (complete ? " complete" : " incomplete") : " not supported");
        }
    }

    private final boolean thisDriveCycle;
    private final boolean milOn;
    private final int dtcCount;
    private final boolean compressionIgnition;
    private final List<Monitor> monitors;

    private MonitorStatus(boolean thisDriveCycle, boolean milOn, int dtcCount, boolean compressionIgnition,
            List<Monitor> monitors) {
        this.thisDriveCycle = thisDriveCycle;
        this.milOn = milOn;
        this.dtcCount = dtcCount;
        this.compressionIgnition = compressionIgnition;
        this.monitors = Collections.unmodifiableList(monitors);
    }

    /**
     * @param data the four data bytes A–D
     * @param thisDriveCycle true for PID 41, whose byte A is reserved
     */
    public static MonitorStatus decode(int[] data, boolean thisDriveCycle) {
        int a = data[0];
        int b = data[1];
        int c = data[2];
        int d = data[3];
        boolean compression = (b & 0x08) != 0;
        List<Monitor> list = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            boolean supported = (b & (1 << i)) != 0;
            boolean incomplete = (b & (1 << (i + 4))) != 0;
            list.add(new Monitor(CONTINUOUS[i], supported, supported && !incomplete));
        }
        String[] names = compression ? COMPRESSION : SPARK;
        for (int i = 0; i < 8; i++) {
            if (names[i] == null) {
                continue;
            }
            boolean supported = (c & (1 << i)) != 0;
            boolean incomplete = (d & (1 << i)) != 0;
            list.add(new Monitor(names[i], supported, supported && !incomplete));
        }
        boolean mil = !thisDriveCycle && (a & 0x80) != 0;
        int count = thisDriveCycle ? 0 : (a & 0x7F);
        return new MonitorStatus(thisDriveCycle, mil, count, compression, list);
    }

    public boolean isThisDriveCycle() {
        return thisDriveCycle;
    }

    /** Malfunction indicator lamp on (PID 01 A7). Always false for PID 41. */
    public boolean milOn() {
        return milOn;
    }

    /** Number of emission-related DTCs (PID 01 A6–A0). 0 for PID 41. */
    public int dtcCount() {
        return dtcCount;
    }

    public boolean compressionIgnition() {
        return compressionIgnition;
    }

    /** All monitors of this ignition type, supported or not. */
    public List<Monitor> monitors() {
        return monitors;
    }

    /** The monitor with this name, or null. */
    public Monitor monitor(String name) {
        for (Monitor m : monitors) {
            if (m.name.equals(name)) {
                return m;
            }
        }
        return null;
    }

    /** True if every supported monitor is complete. */
    public boolean allSupportedComplete() {
        for (Monitor m : monitors) {
            if (m.supported && !m.complete) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (!thisDriveCycle) {
            sb.append("MIL ").append(milOn ? "on" : "off").append(", ").append(dtcCount).append(" DTCs, ");
        }
        sb.append(compressionIgnition ? "compression ignition" : "spark ignition");
        for (Monitor m : monitors) {
            if (m.supported) {
                sb.append("; ").append(m);
            }
        }
        return sb.toString();
    }
}
