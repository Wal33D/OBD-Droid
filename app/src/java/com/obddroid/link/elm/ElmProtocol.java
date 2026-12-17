package com.obddroid.link.elm;

import java.util.Locale;

/** Vehicle protocol numbers of the ELM327 ({@code ATSP h}, {@code ATDPN}; spec 4.3). */
public enum ElmProtocol {
    AUTO('0', "Automatic", Family.NONE),
    J1850_PWM('1', "SAE J1850 PWM (41.6 kbaud)", Family.J1850),
    J1850_VPW('2', "SAE J1850 VPW (10.4 kbaud)", Family.J1850),
    ISO_9141_2('3', "ISO 9141-2 (5 baud init, 10.4 kbaud)", Family.K_LINE),
    ISO_14230_4_KWP_5BAUD('4', "ISO 14230-4 KWP (5 baud init, 10.4 kbaud)", Family.K_LINE),
    ISO_14230_4_KWP_FAST('5', "ISO 14230-4 KWP (fast init, 10.4 kbaud)", Family.K_LINE),
    ISO_15765_4_CAN_11_500('6', "ISO 15765-4 CAN (11 bit ID, 500 kbaud)", Family.CAN_11),
    ISO_15765_4_CAN_29_500('7', "ISO 15765-4 CAN (29 bit ID, 500 kbaud)", Family.CAN_29),
    ISO_15765_4_CAN_11_250('8', "ISO 15765-4 CAN (11 bit ID, 250 kbaud)", Family.CAN_11),
    ISO_15765_4_CAN_29_250('9', "ISO 15765-4 CAN (29 bit ID, 250 kbaud)", Family.CAN_29),
    SAE_J1939_CAN_29_250('A', "SAE J1939 CAN (29 bit ID, 250 kbaud)", Family.CAN_29),
    USER1_CAN('B', "User1 CAN", Family.CAN_11),
    USER2_CAN('C', "User2 CAN", Family.CAN_11);

    /** How frames and headers look on this protocol. */
    public enum Family {
        NONE, J1850, K_LINE, CAN_11, CAN_29
    }

    private final char code;
    private final String displayName;
    private final Family family;

    ElmProtocol(char code, String displayName, Family family) {
        this.code = code;
        this.displayName = displayName;
        this.family = family;
    }

    /** The protocol digit used by {@code ATSP} and returned by {@code ATDPN}. */
    public char code() {
        return code;
    }

    public String displayName() {
        return displayName;
    }

    public Family family() {
        return family;
    }

    public boolean isCan() {
        return family == Family.CAN_11 || family == Family.CAN_29;
    }

    /** ISO 9141-2 or ISO 14230-4: headers carry a sum checksum (spec 4.5). */
    public boolean isKLine() {
        return family == Family.K_LINE;
    }

    public boolean isJ1850() {
        return family == Family.J1850;
    }

    public static ElmProtocol fromCode(char code) {
        char c = Character.toUpperCase(code);
        for (ElmProtocol p : values()) {
            if (p.code == c) {
                return p;
            }
        }
        return null;
    }

    /** An {@code ATDPN} answer: the protocol, and whether the adapter found it by itself. */
    public static final class Detected {
        public final ElmProtocol protocol;
        public final boolean automatic;

        Detected(ElmProtocol protocol, boolean automatic) {
            this.protocol = protocol;
            this.automatic = automatic;
        }

        @Override
        public String toString() {
            return (automatic ? "auto " : "") + protocol;
        }
    }

    /**
     * Parses an {@code ATDPN} reply line: {@code "A6"} is protocol 6 found automatically,
     * {@code "3"} is protocol 3 set by the user (spec 4.3, vectors ELM-04 and ELM-05).
     * Returns null if the line is not a protocol number.
     */
    public static Detected parseDpn(String line) {
        String c = Hex.compact(line).toUpperCase(Locale.ROOT);
        if (c.length() == 2 && c.charAt(0) == 'A') {
            ElmProtocol p = fromCode(c.charAt(1));
            return p == null ? null : new Detected(p, true);
        }
        if (c.length() == 1) {
            ElmProtocol p = fromCode(c.charAt(0));
            return p == null ? null : new Detected(p, false);
        }
        return null;
    }
}
