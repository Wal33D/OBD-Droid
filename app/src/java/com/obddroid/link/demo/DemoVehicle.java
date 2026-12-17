package com.obddroid.link.demo;

import com.obddroid.link.Clock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * The simulated car behind the demo source (spec C17, 3.5): an engine ECU and a transmission ECU
 * on an ISO 15765-4 CAN 11-bit bus, answering OBD requests as J1979 describes. {@link DemoAdapter}
 * puts an ELM327 in front of it.
 *
 * <p>The car is driving from the moment it is made. Its values follow a 120-second drive cycle
 * (idle, pull away, cruise at 90 km/h, slow to 50, stop) while the engine warms up and the fuel
 * level falls, so live data moves. It has trouble codes (stored P0301 and P0420, pending P0171,
 * permanent P0420), a freeze frame stored by P0301, a VIN, calibration IDs, CVNs, ECU names and
 * Service 06 results for the oxygen sensor and catalyst monitors. Clearing codes (Service 04) is
 * accepted: stored and pending codes, the freeze frame and the monitors reset; the permanent
 * code stays; the readiness monitors complete again over the following minutes, and once the
 * catalyst monitor has run, P0420 comes back as pending, because the catalyst is still bad.
 *
 * <p>Every value is a function of the injected {@link Clock}, so tests with a virtual clock know
 * exactly what the car reports. Thread-safe.
 */
public final class DemoVehicle {

    /** Reply address of the engine ECU (it listens on 7E0, spec 4.5). */
    public static final int ENGINE = 0x7E8;
    /** Reply address of the transmission ECU (it listens on 7E1). */
    public static final int TRANSMISSION = 0x7E9;
    /** The functional (broadcast) request address [15765-4]. */
    public static final int FUNCTIONAL = 0x7DF;

    /** The car's VIN. The WMI is not assigned to any maker; the check digit is valid [CFR565]. */
    public static final String VIN = "0BDDR01D7TD000117";
    /** Calibration IDs (Service 09 INFOTYPE 04), 16 characters each. */
    public static final String ENGINE_CALIBRATION_ID = "OBDDROIDDEMOECM1";
    public static final String TRANSMISSION_CALIBRATION_ID = "OBDDROIDDEMOTCM1";
    /** Calibration verification numbers (INFOTYPE 06). */
    public static final int ENGINE_CVN = 0x5EED0B0D;
    public static final int TRANSMISSION_CVN = 0x7C3A9D12;

    /** Length of one drive cycle. */
    public static final long CYCLE_MILLIS = 120_000L;

    /** Drive-cycle speed profile: seconds into the cycle and km/h, linear in between. */
    private static final double[] PROFILE_S = {0, 15, 30, 70, 80, 95, 110, 120};
    private static final double[] PROFILE_KMH = {0, 0, 90, 90, 50, 50, 0, 0};
    /** Engine rpm per km/h in gears 1 to 5. */
    private static final double[] RPM_PER_KMH = {118, 70, 48, 36, 26};
    private static final double[] GEAR_TOP_KMH = {18, 35, 55, 75};
    private static final double IDLE_RPM = 780;

    /** Seconds after engine start (or a clear) at which the readiness monitors complete. */
    static final int O2_HEATER_DONE_S = 60;
    static final int O2_SENSOR_DONE_S = 180;
    static final int CATALYST_DONE_S = 300;
    static final int EGR_DONE_S = 420;

    /** Monitor bits of PID 01 byte C / D for spark ignition [J1979-DA PID 01]. */
    private static final int MON_CATALYST = 0x01;
    private static final int MON_EVAP = 0x04;
    private static final int MON_O2_SENSOR = 0x20;
    private static final int MON_O2_HEATER = 0x40;
    private static final int MON_EGR = 0x80;
    private static final int MONITORS_SUPPORTED = MON_CATALYST | MON_EVAP | MON_O2_SENSOR | MON_O2_HEATER | MON_EGR;

    /** History before the demo started: as if the codes were cleared 42 hours of driving ago. */
    private static final double KM_SINCE_CLEAR_AT_START = 1873;
    private static final double MINUTES_SINCE_CLEAR_AT_START = 2520;
    private static final int WARM_UPS_SINCE_CLEAR_AT_START = 41;
    private static final double KM_WITH_MIL_AT_START = 37;
    private static final double MINUTES_WITH_MIL_AT_START = 52;
    private static final double ODOMETER_KM_AT_START = 48211.4;

    private static final int[] ENGINE_PIDS = {
        0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x14, 0x15,
        0x1C, 0x1F, 0x21, 0x2F, 0x30, 0x31, 0x33, 0x3C, 0x41, 0x42, 0x46, 0x4D, 0x4E, 0x51, 0x5C, 0xA6,
    };
    private static final int[] FREEZE_FRAME_PIDS = {
        0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11,
    };
    private static final int[] ENGINE_INFO_TYPES = {0x02, 0x04, 0x06, 0x0A};
    private static final int[] TRANSMISSION_INFO_TYPES = {0x04, 0x06, 0x0A};
    private static final int[] ENGINE_MIDS = {0x01, 0x21};

    private static final String MISFIRE = "P0301";
    private static final String CATALYST = "P0420";
    private static final String LEAN = "P0171";

    private final Clock clock;
    private final long startMillis;
    private final double cycleKm;

    private final List<String> stored = new ArrayList<>(Arrays.asList(MISFIRE, CATALYST));
    private final List<String> pending = new ArrayList<>(Collections.singletonList(LEAN));
    private final List<String> permanent = new ArrayList<>(Collections.singletonList(CATALYST));
    private boolean freezeFrameStored = true;
    /** Engine-run seconds at the last clear, or negative if never cleared in this session. */
    private double clearedAtS = -1;

    /** A car whose engine starts now, by {@code clock}. */
    public DemoVehicle(Clock clock) {
        this.clock = clock;
        this.startMillis = clock.nowMillis();
        this.cycleKm = distanceInCycleKm(PROFILE_S[PROFILE_S.length - 1]);
    }

    /** One ECU's reply: its reply address and the response bytes (service + 0x40, ...). */
    public static final class Reply {
        public final int ecu;
        private final byte[] payload;

        Reply(int ecu, byte[] payload) {
            this.ecu = ecu;
            this.payload = payload;
        }

        public byte[] payload() {
            return payload.clone();
        }
    }

    /**
     * Answers one request. A functional request ({@link #FUNCTIONAL}) reaches both ECUs; a physical
     * one ({@code 7E0} or {@code 7E1}) reaches one, and no ECU listens on the other addresses.
     * As on a real bus, an ECU stays silent for a PID it does not support and for a functional
     * request of a service it does not have; a physical request of such a service gets a negative
     * response {@code 7F sid 11} [14229].
     *
     * @return the replies in ECU order; empty when nobody answered (the adapter says NO DATA)
     */
    public synchronized List<Reply> answer(byte[] request, int target) {
        List<Reply> replies = new ArrayList<>();
        if (request.length == 0) {
            return replies;
        }
        Conditions now = conditions(engineSeconds());
        for (int ecu : new int[] {ENGINE, TRANSMISSION}) {
            boolean physical = target == ecu - 8;
            if (target != FUNCTIONAL && !physical) {
                continue;
            }
            int[] req = new int[request.length];
            for (int i = 0; i < req.length; i++) {
                req[i] = request[i] & 0xFF;
            }
            int[] reply = ecu == ENGINE ? engine(req, now) : transmission(req);
            if (reply == null && physical) {
                reply = new int[] {0x7F, req[0], 0x11};
            }
            if (reply != null) {
                replies.add(new Reply(ecu, toBytes(reply)));
            }
        }
        return replies;
    }

    /** Battery voltage at the diagnostic connector, as the adapter's {@code ATRV} reads it. */
    public synchronized double batteryVolts() {
        return conditions(engineSeconds()).moduleVolts;
    }

    /** Vehicle speed now, km/h. */
    public synchronized double speedKmh() {
        return conditions(engineSeconds()).speedKmh;
    }

    /** Engine speed now, rpm. */
    public synchronized double engineRpm() {
        return conditions(engineSeconds()).rpm;
    }

    /** Engine coolant temperature now, °C. */
    public synchronized double coolantC() {
        return conditions(engineSeconds()).coolantC;
    }

    /** Stored (Service 03) codes of the engine ECU. */
    public synchronized List<String> storedDtcs() {
        return new ArrayList<>(stored);
    }

    /** Pending (Service 07) codes of the engine ECU. */
    public synchronized List<String> pendingDtcs() {
        return currentPending(engineSeconds());
    }

    /** Permanent (Service 0A) codes of the engine ECU. */
    public synchronized List<String> permanentDtcs() {
        return new ArrayList<>(permanent);
    }

    // ---- the engine ECU ------------------------------------------------------------------------

    private int[] engine(int[] req, Conditions now) {
        switch (req[0]) {
            case 0x01:
                return currentData(req, now);
            case 0x02:
                return freezeFrame(req);
            case 0x03:
                return req.length == 1 ? dtcReply(0x43, stored) : null;
            case 0x04:
                if (req.length != 1) {
                    return null;
                }
                clear(now.engineS);
                return new int[] {0x44};
            case 0x06:
                return req.length == 2 ? monitorResults(req[1], now.engineS) : null;
            case 0x07:
                return req.length == 1 ? dtcReply(0x47, currentPending(now.engineS)) : null;
            case 0x09:
                return req.length == 2 ? vehicleInfo(req[1], true) : null;
            case 0x0A:
                return req.length == 1 ? dtcReply(0x4A, permanent) : null;
            default:
                return null;
        }
    }

    /** Service 01, one to six PIDs per request on CAN [J1979]. */
    private int[] currentData(int[] req, Conditions now) {
        if (req.length < 2 || req.length > 7) {
            return null;
        }
        List<Integer> out = new ArrayList<>();
        out.add(0x41);
        for (int i = 1; i < req.length; i++) {
            int pid = req[i];
            int[] data = isBitmapPid(pid) ? bitmap(pid, ENGINE_PIDS) : contains(ENGINE_PIDS, pid) ? encode(pid, now) : null;
            if (data != null) {
                out.add(pid);
                for (int b : data) {
                    out.add(b);
                }
            }
        }
        return out.size() > 1 ? toArray(out) : null;
    }

    /** Service 02 (pid, frame) pairs; only frame 0 exists [J1979]. */
    private int[] freezeFrame(int[] req) {
        if (req.length < 3 || (req.length - 1) % 2 != 0) {
            return null;
        }
        List<Integer> out = new ArrayList<>();
        out.add(0x42);
        for (int i = 1; i + 1 < req.length; i += 2) {
            int pid = req[i];
            int frame = req[i + 1];
            if (frame != 0) {
                continue;
            }
            int[] data;
            if (isBitmapPid(pid)) {
                data = bitmap(pid, freezeFrameStored ? FREEZE_FRAME_PIDS : new int[] {0x02});
            } else if (pid == 0x02) {
                data = freezeFrameStored ? Dtcs.encode(MISFIRE) : new int[] {0x00, 0x00};
            } else {
                data = freezeFrameStored && contains(FREEZE_FRAME_PIDS, pid) ? encode(pid, Conditions.FREEZE_FRAME) : null;
            }
            if (data != null) {
                out.add(pid);
                out.add(frame);
                for (int b : data) {
                    out.add(b);
                }
            }
        }
        return out.size() > 1 ? toArray(out) : null;
    }

    /** Services 03, 07 and 0A on CAN: count byte, then two bytes per code [J1979, J2012]. */
    private static int[] dtcReply(int sid, List<String> codes) {
        int[] out = new int[2 + 2 * codes.size()];
        out[0] = sid;
        out[1] = codes.size();
        for (int i = 0; i < codes.size(); i++) {
            int[] dtc = Dtcs.encode(codes.get(i));
            out[2 + 2 * i] = dtc[0];
            out[3 + 2 * i] = dtc[1];
        }
        return out;
    }

    private void clear(double engineS) {
        stored.clear();
        pending.clear();
        freezeFrameStored = false;
        clearedAtS = engineS;
    }

    private List<String> currentPending(double engineS) {
        List<String> codes = new ArrayList<>(pending);
        if (clearedAtS >= 0 && engineS - clearedAtS >= CATALYST_DONE_S && !codes.contains(CATALYST)) {
            codes.add(CATALYST);
        }
        return codes;
    }

    /** Monitors not yet complete {@code seconds} after a reset (PID 01 / 41 byte D). */
    private static int incomplete(double seconds) {
        int bits = MON_EVAP; // needs a cold soak overnight: never completes in a demo
        if (seconds < O2_HEATER_DONE_S) {
            bits |= MON_O2_HEATER;
        }
        if (seconds < O2_SENSOR_DONE_S) {
            bits |= MON_O2_SENSOR;
        }
        if (seconds < CATALYST_DONE_S) {
            bits |= MON_CATALYST;
        }
        if (seconds < EGR_DONE_S) {
            bits |= MON_EGR;
        }
        return bits;
    }

    /** Service 06 on CAN: {@code 46} then 9-byte records {@code MID TID UASID value min max} (spec 5.4). */
    private int[] monitorResults(int mid, double engineS) {
        if (isBitmapPid(mid)) {
            int[] map = bitmap(mid, ENGINE_MIDS);
            return map == null ? null : new int[] {0x46, mid, map[0], map[1], map[2], map[3]};
        }
        double sinceReset = clearedAtS >= 0 ? engineS - clearedAtS : Double.MAX_VALUE;
        int[][] records;
        if (mid == 0x01) {
            boolean done = sinceReset >= O2_SENSOR_DONE_S;
            records = new int[][] {
                // TID 01 rich-to-lean threshold, UASID 0B (0.001 V): 0.450 V within 0.400-0.500 V.
                done ? new int[] {0x01, 0x0B, 450, 400, 500} : new int[] {0x01, 0x0B, 0, 0, 0},
                // TID 05 rich-to-lean switch time, UASID 10 (1 ms): 92 ms, at most 150 ms.
                done ? new int[] {0x05, 0x10, 92, 0, 150} : new int[] {0x05, 0x10, 0, 0, 0},
            };
        } else if (mid == 0x21) {
            boolean done = sinceReset >= CATALYST_DONE_S;
            // Manufacturer TID 83, UASID 01 (raw): oxygen storage index 872, at most 750: failed.
            records = new int[][] {done ? new int[] {0x83, 0x01, 872, 0, 750} : new int[] {0x83, 0x01, 0, 0, 0}};
        } else {
            return null;
        }
        int[] out = new int[1 + 9 * records.length];
        out[0] = 0x46;
        for (int i = 0; i < records.length; i++) {
            int[] r = records[i];
            int p = 1 + 9 * i;
            out[p] = mid;
            out[p + 1] = r[0];
            out[p + 2] = r[1];
            putWord(out, p + 3, r[2]);
            putWord(out, p + 5, r[3]);
            putWord(out, p + 7, r[4]);
        }
        return out;
    }

    /** Service 09 on CAN: {@code 49 infotype count data} (spec 8); INFOTYPE 00 has no count. */
    private static int[] vehicleInfo(int infoType, boolean engine) {
        int[] supported = engine ? ENGINE_INFO_TYPES : TRANSMISSION_INFO_TYPES;
        if (isBitmapPid(infoType)) {
            int[] map = bitmap(infoType, supported);
            return map == null ? null : new int[] {0x49, infoType, map[0], map[1], map[2], map[3]};
        }
        if (!contains(supported, infoType)) {
            return null;
        }
        byte[] data;
        switch (infoType) {
            case 0x02:
                data = VIN.getBytes(StandardCharsets.US_ASCII);
                break;
            case 0x04:
                data = (engine ? ENGINE_CALIBRATION_ID : TRANSMISSION_CALIBRATION_ID).getBytes(StandardCharsets.US_ASCII);
                break;
            case 0x06:
                int cvn = engine ? ENGINE_CVN : TRANSMISSION_CVN;
                data = new byte[] {(byte) (cvn >>> 24), (byte) (cvn >>> 16), (byte) (cvn >>> 8), (byte) cvn};
                break;
            default: // 0x0A
                data = ecuName(engine ? "ECM" : "TCM", engine ? "EngineControl" : "TransmissionCtl");
                break;
        }
        int[] out = new int[3 + data.length];
        out[0] = 0x49;
        out[1] = infoType;
        out[2] = 0x01;
        for (int i = 0; i < data.length; i++) {
            out[3 + i] = data[i] & 0xFF;
        }
        return out;
    }

    /** INFOTYPE 0A: 4-character acronym, NUL padded, {@code -}, 15-character name, NUL padded. */
    private static byte[] ecuName(String acronym, String name) {
        byte[] out = new byte[20];
        byte[] a = acronym.getBytes(StandardCharsets.US_ASCII);
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(a, 0, out, 0, Math.min(4, a.length));
        out[4] = '-';
        System.arraycopy(n, 0, out, 5, Math.min(15, n.length));
        return out;
    }

    // ---- the transmission ECU ------------------------------------------------------------------

    /** Emission-related codes (none) and identification; no current data. */
    private static int[] transmission(int[] req) {
        switch (req[0]) {
            case 0x03:
            case 0x07:
            case 0x0A:
                return req.length == 1 ? new int[] {req[0] + 0x40, 0x00} : null;
            case 0x04:
                return req.length == 1 ? new int[] {0x44} : null;
            case 0x09:
                return req.length == 2 ? vehicleInfo(req[1], false) : null;
            default:
                return null;
        }
    }

    // ---- the physics -----------------------------------------------------------------------------

    private double engineSeconds() {
        return Math.max(0, clock.nowMillis() - startMillis) / 1000.0;
    }

    /** What the engine is doing {@code t} seconds after it started. */
    private Conditions conditions(double t) {
        double inCycle = t % (CYCLE_MILLIS / 1000.0);
        int seg = segment(inCycle);
        double speed = interpolate(seg, inCycle);
        double accel = (PROFILE_KMH[seg + 1] - PROFILE_KMH[seg]) / (PROFILE_S[seg + 1] - PROFILE_S[seg]); // km/h per s
        Conditions c = new Conditions();
        c.engineS = t;
        c.speedKmh = speed;
        if (speed < 1) {
            c.rpm = IDLE_RPM + 12 * Math.sin(t * 2.1);
        } else {
            int gear = 0;
            while (gear < GEAR_TOP_KMH.length && speed >= GEAR_TOP_KMH[gear]) {
                gear++;
            }
            c.rpm = Math.max(900, speed * RPM_PER_KMH[gear]);
        }
        double load = speed < 1 ? 21 : accel < -0.1 ? 12 : 18 + speed * 0.25 + Math.max(0, accel) * 4.5;
        c.loadPct = clamp(load, 0, 100);
        c.throttlePct = clamp(12 + (c.loadPct - 12) * 0.7, 0, 100);
        c.mapKpa = clamp(25 + c.loadPct * 0.75, 0, 101);
        c.mafGs = c.rpm * c.loadPct / 100 * 0.016;
        c.timingDeg = clamp(10 + (c.rpm - IDLE_RPM) / 150 - c.loadPct * 0.08, -64, 63.5);
        double warm = 1 - Math.exp(-t / 100);
        c.coolantC = 90 - 68 * Math.exp(-t / 100);
        c.intakeC = 24 + 9 * (1 - Math.exp(-t / 400)) - speed * 0.03;
        c.oilC = 94 - 72 * Math.exp(-t / 160);
        c.catalystC = 20 + (420 + c.loadPct * 3) * (1 - Math.exp(-t / 150));
        c.fuelPct = Math.max(5, 63 - t * 0.004);
        c.moduleVolts = 14.1 + 0.08 * Math.sin(t / 7);
        c.shortTrimPct = 1.5 + 2.3 * Math.sin(t * 0.9) * warm;
        c.longTrimPct = 7.0;
        c.o2Volts1 = 0.45 + 0.4 * Math.sin(t * 4.8) * warm;
        c.o2Volts2 = 0.68 + 0.03 * Math.sin(t * 0.3);
        c.fuelSystem = c.coolantC < 60 ? 0x01 : accel < -0.1 && speed > 1 ? 0x04 : 0x02;
        double drivenKm = drivenKm(t);
        boolean cleared = clearedAtS >= 0;
        double drivenAtClear = cleared ? drivenKm(clearedAtS) : 0;
        c.kmSinceClear = cleared ? drivenKm - drivenAtClear : KM_SINCE_CLEAR_AT_START + drivenKm;
        c.minutesSinceClear = cleared ? (t - clearedAtS) / 60 : MINUTES_SINCE_CLEAR_AT_START + t / 60;
        c.warmUps = cleared ? 0 : WARM_UPS_SINCE_CLEAR_AT_START;
        boolean mil = !stored.isEmpty();
        c.kmWithMil = mil ? KM_WITH_MIL_AT_START + drivenKm : 0;
        c.minutesWithMil = mil ? MINUTES_WITH_MIL_AT_START + t / 60 : 0;
        c.odometerKm = ODOMETER_KM_AT_START + drivenKm;
        c.mil = mil;
        c.storedCount = stored.size();
        c.incompleteSinceClear = cleared ? incomplete(t - clearedAtS) : 0;
        c.incompleteThisCycle = incomplete(t);
        return c;
    }

    private static int segment(double inCycle) {
        for (int i = 0; i < PROFILE_S.length - 2; i++) {
            if (inCycle < PROFILE_S[i + 1]) {
                return i;
            }
        }
        return PROFILE_S.length - 2;
    }

    private static double interpolate(int seg, double inCycle) {
        double f = (inCycle - PROFILE_S[seg]) / (PROFILE_S[seg + 1] - PROFILE_S[seg]);
        return PROFILE_KMH[seg] + f * (PROFILE_KMH[seg + 1] - PROFILE_KMH[seg]);
    }

    /** Kilometres driven in the first {@code inCycle} seconds of a cycle (exact for a linear profile). */
    private static double distanceInCycleKm(double inCycle) {
        double km = 0;
        for (int i = 0; i + 1 < PROFILE_S.length && PROFILE_S[i] < inCycle; i++) {
            double end = Math.min(inCycle, PROFILE_S[i + 1]);
            double v0 = PROFILE_KMH[i];
            double v1 = interpolate(i, end);
            km += (v0 + v1) / 2 * (end - PROFILE_S[i]) / 3600;
        }
        return km;
    }

    private double drivenKm(double t) {
        double cycleS = CYCLE_MILLIS / 1000.0;
        return Math.floor(t / cycleS) * cycleKm + distanceInCycleKm(t % cycleS);
    }

    // ---- encoding (spec 6.2, inverted) ---------------------------------------------------------

    /** The data bytes of a Service 01 / 02 PID, or null if the PID is not one this car reports. */
    private static int[] encode(int pid, Conditions c) {
        switch (pid) {
            case 0x01:
                return new int[] {(c.mil ? 0x80 : 0) | Math.min(0x7F, c.storedCount), 0x07, MONITORS_SUPPORTED, c.incompleteSinceClear};
            case 0x03:
                return new int[] {c.fuelSystem, 0x00};
            case 0x04:
                return one(c.loadPct * 255 / 100);
            case 0x05:
                return one(c.coolantC + 40);
            case 0x06:
                return one((c.shortTrimPct + 100) * 128 / 100);
            case 0x07:
                return one((c.longTrimPct + 100) * 128 / 100);
            case 0x0B:
                return one(c.mapKpa);
            case 0x0C:
                return two(c.rpm * 4);
            case 0x0D:
                return one(c.speedKmh);
            case 0x0E:
                return one((c.timingDeg + 64) * 2);
            case 0x0F:
                return one(c.intakeC + 40);
            case 0x10:
                return two(c.mafGs * 100);
            case 0x11:
                return one(c.throttlePct * 255 / 100);
            case 0x13:
                return new int[] {0x03}; // bank 1 sensors 1 and 2
            case 0x14:
                return new int[] {one(c.o2Volts1 * 200)[0], one((c.shortTrimPct + 100) * 128 / 100)[0]};
            case 0x15:
                return new int[] {one(c.o2Volts2 * 200)[0], 0xFF}; // downstream: not used for trim
            case 0x1C:
                return new int[] {0x01}; // OBD-II as defined by CARB
            case 0x1F:
                return two(c.engineS);
            case 0x21:
                return two(c.kmWithMil);
            case 0x2F:
                return one(c.fuelPct * 255 / 100);
            case 0x30:
                return one(c.warmUps);
            case 0x31:
                return two(c.kmSinceClear);
            case 0x33:
                return new int[] {99};
            case 0x3C:
                return two((c.catalystC + 40) * 10);
            case 0x41:
                return new int[] {0x00, 0x07, MONITORS_SUPPORTED, c.incompleteThisCycle};
            case 0x42:
                return two(c.moduleVolts * 1000);
            case 0x46:
                return new int[] {21 + 40};
            case 0x4D:
                return two(c.minutesWithMil);
            case 0x4E:
                return two(c.minutesSinceClear);
            case 0x51:
                return new int[] {0x01}; // gasoline
            case 0x5C:
                return one(c.oilC + 40);
            case 0xA6:
                long tenths = Math.round(c.odometerKm * 10);
                return new int[] {(int) (tenths >>> 24) & 0xFF, (int) (tenths >>> 16) & 0xFF, (int) (tenths >>> 8) & 0xFF,
                    (int) tenths & 0xFF};
            default:
                return null;
        }
    }

    private static int[] one(double raw) {
        return new int[] {(int) clamp(Math.round(raw), 0, 0xFF)};
    }

    private static int[] two(double raw) {
        int v = (int) clamp(Math.round(raw), 0, 0xFFFF);
        return new int[] {v >>> 8, v & 0xFF};
    }

    private static void putWord(int[] out, int at, int value) {
        out[at] = (value >>> 8) & 0xFF;
        out[at + 1] = value & 0xFF;
    }

    // ---- bitmaps (spec 5.1) ----------------------------------------------------------------------

    private static boolean isBitmapPid(int pid) {
        return pid % 0x20 == 0;
    }

    /**
     * The 4-byte support bitmap at {@code base} for {@code numbers}; its last bit says whether the
     * next range has any. Null for a range past the last supported number, which the ECU does not
     * answer.
     */
    private static int[] bitmap(int base, int[] numbers) {
        TreeSet<Integer> set = new TreeSet<>();
        for (int n : numbers) {
            set.add(n);
        }
        if (base != 0 && (set.isEmpty() || set.last() <= base)) {
            return null;
        }
        int[] out = new int[4];
        for (int n = 1; n <= 0x20; n++) {
            int number = base + n;
            boolean on = n == 0x20 ? !set.isEmpty() && set.last() > number : set.contains(number);
            if (on) {
                out[(n - 1) / 8] |= 0x80 >>> ((n - 1) % 8);
            }
        }
        return out;
    }

    private static boolean contains(int[] values, int value) {
        for (int v : values) {
            if (v == value) {
                return true;
            }
        }
        return false;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int[] toArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = list.get(i);
        }
        return out;
    }

    private static byte[] toBytes(int[] values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    /** The engine's state at one moment, in physical units. */
    private static final class Conditions {

        /** The moment P0301 stored freeze frame 0: pulling away in second gear, warm engine. */
        static final Conditions FREEZE_FRAME = new Conditions();

        static {
            Conditions f = FREEZE_FRAME;
            f.fuelSystem = 0x02;
            f.loadPct = 47.1;
            f.coolantC = 88;
            f.shortTrimPct = 6.3;
            f.longTrimPct = 7.0;
            f.mapKpa = 61;
            f.rpm = 2140;
            f.speedKmh = 31;
            f.timingDeg = 14.5;
            f.intakeC = 31;
            f.throttlePct = 26.7;
        }

        double engineS;
        double speedKmh;
        double rpm;
        double loadPct;
        double throttlePct;
        double mapKpa;
        double mafGs;
        double timingDeg;
        double coolantC;
        double intakeC;
        double oilC;
        double catalystC;
        double fuelPct;
        double moduleVolts;
        double shortTrimPct;
        double longTrimPct;
        double o2Volts1;
        double o2Volts2;
        int fuelSystem;
        double kmSinceClear;
        double minutesSinceClear;
        int warmUps;
        double kmWithMil;
        double minutesWithMil;
        double odometerKm;
        boolean mil;
        int storedCount;
        int incompleteSinceClear;
        int incompleteThisCycle;
    }

    /** Two-byte DTC encoding [J2012], the inverse of spec 7.1. */
    static final class Dtcs {

        private Dtcs() {
        }

        static int[] encode(String code) {
            int letter = code.length() == 5 ? "PCBU".indexOf(code.charAt(0)) : -1;
            int first = letter < 0 ? -1 : code.charAt(1) - '0';
            int second = letter < 0 ? -1 : Character.digit(code.charAt(2), 16);
            int high = letter < 0 ? -1 : Character.digit(code.charAt(3), 16);
            int low = letter < 0 ? -1 : Character.digit(code.charAt(4), 16);
            if (letter < 0 || first < 0 || first > 3 || second < 0 || high < 0 || low < 0) {
                throw new IllegalArgumentException("not a DTC: " + code);
            }
            return new int[] {(letter << 6) | (first << 4) | second, (high << 4) | low};
        }
    }
}
