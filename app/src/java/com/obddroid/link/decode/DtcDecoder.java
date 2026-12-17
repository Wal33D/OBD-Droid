package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.Hex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Decodes two-byte DTCs [SAE J2012 / ISO 15031-6] and Service 03/07/0A replies [J1979]. */
public final class DtcDecoder {

    private static final char[] LETTERS = {'P', 'C', 'B', 'U'};

    private DtcDecoder() {
    }

    /**
     * Two bytes {@code H L} as a code (spec 7.1): letter from H7–H6, first digit from H5–H4,
     * second character from H3–H0, last two characters from L. {@code 01 33} is P0133.
     * {@code 00 00} still decodes to P0000; callers skip it as fill.
     */
    public static String code(int high, int low) {
        StringBuilder sb = new StringBuilder(5);
        sb.append(LETTERS[(high >> 6) & 0x03]);
        sb.append((char) ('0' + ((high >> 4) & 0x03)));
        sb.append(Character.toUpperCase(Character.forDigit(high & 0x0F, 16)));
        sb.append(Hex.byteHex(low));
        return sb.toString();
    }

    /** The DTCs of one reply message, and what its count byte said. */
    public static final class Result {
        private final List<Dtc> dtcs;
        private final int declaredCount;
        private final boolean malformed;

        Result(List<Dtc> dtcs, int declaredCount, boolean malformed) {
            this.dtcs = Collections.unmodifiableList(dtcs);
            this.declaredCount = declaredCount;
            this.malformed = malformed;
        }

        public List<Dtc> dtcs() {
            return dtcs;
        }

        /** The CAN count byte, or -1 for the non-CAN layout. */
        public int declaredCount() {
            return declaredCount;
        }

        /** True when a CAN count byte disagrees with the codes received (trust the codes; log it). */
        public boolean countMismatch() {
            return declaredCount >= 0 && declaredCount != dtcs.size();
        }

        /** True when the message ended in half a code. */
        public boolean malformed() {
            return malformed;
        }
    }

    /**
     * Decodes one positive Service 03, 07 or 0A message (spec 5, 7.1).
     *
     * @param message payload starting {@code 43}, {@code 47} or {@code 4A}
     * @param can true: the byte after the service byte is the DTC count (ISO 15765-4). false:
     *     no count byte, codes in pairs with {@code 00 00} fill (ISO 9141-2, 14230-4, J1850).
     *     null (protocol unknown): decided by length, since a count byte makes the length after
     *     the service byte odd
     */
    public static Result decode(EcuMessage message, Dtc.Kind kind, Boolean can) {
        int[] p = message.payload();
        int rest = p.length - 1;
        boolean hasCount = can != null ? can : (rest % 2) == 1;
        int start = hasCount ? 2 : 1;
        int declared = hasCount && p.length > 1 ? p[1] : -1;
        List<Dtc> list = new ArrayList<>();
        int i = start;
        for (; i + 1 < p.length; i += 2) {
            if (p[i] == 0 && p[i + 1] == 0) {
                continue;
            }
            list.add(new Dtc(code(p[i], p[i + 1]), message.ecu(), kind));
        }
        boolean malformed = i < p.length;
        return new Result(list, declared, malformed);
    }
}
