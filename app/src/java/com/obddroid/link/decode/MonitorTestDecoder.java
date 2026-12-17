package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Decodes Service 06 responses (spec 5, C11) [J1979, J1979-DA].
 *
 * <ul>
 *   <li>CAN: {@code 46} then one 9-byte record per test:
 *       {@code MID TID UASID valueHi valueLo minHi minLo maxHi maxLo}.</li>
 *   <li>K-line and J1850: {@code 46 TID limitType|componentId valueHi valueLo limitHi limitLo},
 *       one test per message.</li>
 * </ul>
 * Supported-number bitmaps ({@code 00}, {@code 20}, ...) are read by discovery (spec 5.1), not here.
 */
public final class MonitorTestDecoder {

    /** Bytes per CAN test record. */
    public static final int CAN_RECORD_LENGTH = 9;
    /** Bytes of a K-line / J1850 Service 06 message. */
    public static final int NON_CAN_LENGTH = 7;

    /** The tests one message carried, and why the rest (if any) could not be read. */
    public static final class Result {
        private final List<MonitorTest> tests;
        private final String malformedReason;

        Result(List<MonitorTest> tests, String malformedReason) {
            this.tests = Collections.unmodifiableList(tests);
            this.malformedReason = malformedReason;
        }

        public List<MonitorTest> tests() {
            return tests;
        }

        public boolean isMalformed() {
            return malformedReason != null;
        }

        /** Why part or all of the message could not be decoded, or null. */
        public String malformedReason() {
            return malformedReason;
        }
    }

    private MonitorTestDecoder() {
    }

    /**
     * Decodes one positive Service 06 message.
     *
     * @param can true for CAN, false for K-line or J1850, null if the protocol is unknown (the
     *            message length then decides: 1 + 9n bytes is CAN, 7 bytes is K-line/J1850)
     */
    public static Result decode(EcuMessage m, Boolean can, MonitorTestTable table) {
        int[] p = m.payload();
        if (p.length < 1 || p[0] != 0x46) {
            return new Result(Collections.<MonitorTest>emptyList(), "not a Service 06 response");
        }
        boolean canFormat;
        if (can != null) {
            canFormat = can;
        } else if (p.length >= 1 + CAN_RECORD_LENGTH && (p.length - 1) % CAN_RECORD_LENGTH == 0) {
            canFormat = true;
        } else if (p.length == NON_CAN_LENGTH) {
            canFormat = false;
        } else {
            return new Result(Collections.<MonitorTest>emptyList(),
                    "length " + p.length + " fits neither Service 06 format");
        }
        return canFormat ? decodeCan(m.ecu(), p, table) : decodeNonCan(m.ecu(), p, table);
    }

    private static Result decodeCan(int ecu, int[] p, MonitorTestTable table) {
        List<MonitorTest> tests = new ArrayList<>();
        String reason = null;
        int at = 1;
        for (; at + CAN_RECORD_LENGTH <= p.length; at += CAN_RECORD_LENGTH) {
            int mid = p[at];
            if (mid % 0x20 == 0) {
                return new Result(tests, "MID " + hex(mid) + " is a supported-MID bitmap");
            }
            int tid = p[at + 1];
            int uasId = p[at + 2];
            UnitAndScaling s = table.scaling(uasId);
            int value = word(p, at + 3);
            int min = word(p, at + 5);
            int max = word(p, at + 7);
            if (s != null) {
                value = s.raw(value);
                min = s.raw(min);
                max = s.raw(max);
            }
            tests.add(new MonitorTest(ecu, mid, tid, uasId, -1, value, min, max, s,
                    table.midName(mid), table.testName(tid)));
        }
        if (at < p.length) {
            reason = tests.isEmpty()
                    ? "too short for a Service 06 test record"
                    : (p.length - at) + " bytes of an incomplete test record at the end";
        }
        return new Result(tests, reason);
    }

    private static Result decodeNonCan(int ecu, int[] p, MonitorTestTable table) {
        if (p.length != NON_CAN_LENGTH) {
            return new Result(Collections.<MonitorTest>emptyList(),
                    "K-line/J1850 Service 06 messages are 7 bytes, got " + p.length);
        }
        int tid = p[1];
        if (tid % 0x20 == 0) {
            return new Result(Collections.<MonitorTest>emptyList(), "TID " + hex(tid) + " is a supported-TID bitmap");
        }
        boolean limitIsMinimum = (p[2] & 0x80) != 0;
        int componentId = p[2] & 0x7F;
        int value = word(p, 3);
        int limit = word(p, 5);
        return new Result(Collections.singletonList(new MonitorTest(ecu, -1, tid, -1, componentId, value,
                limitIsMinimum ? Integer.valueOf(limit) : null, limitIsMinimum ? null : Integer.valueOf(limit),
                null, null, table.testName(tid))), null);
    }

    private static int word(int[] p, int at) {
        return (p[at] << 8) | p[at + 1];
    }

    private static String hex(int b) {
        return String.format(java.util.Locale.ROOT, "%02X", b);
    }
}
