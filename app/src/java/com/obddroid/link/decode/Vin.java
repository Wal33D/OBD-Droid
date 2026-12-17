package com.obddroid.link.decode;

/** VIN checks from 49 CFR Part 565 (spec 8). */
public final class Vin {

    private static final int[] WEIGHTS = {8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2};

    private Vin() {
    }

    /** The result of checking a VIN. */
    public static final class Check {
        public final String vin;
        /** 17 characters, digits and capital letters other than I, O and Q. */
        public final boolean wellFormed;
        /** The check digit computed from the other 16 characters, or 0 if not well formed. */
        public final char expectedCheckDigit;
        /** True if position 9 equals the computed check digit. */
        public final boolean checkDigitValid;

        Check(String vin, boolean wellFormed, char expected, boolean valid) {
            this.vin = vin;
            this.wellFormed = wellFormed;
            this.expectedCheckDigit = expected;
            this.checkDigitValid = valid;
        }

        /**
         * A failed check digit is shown but flagged, since some non-North-American VINs do not
         * use it.
         */
        public boolean shouldFlag() {
            return !wellFormed || !checkDigitValid;
        }
    }

    public static Check check(String vin) {
        if (vin == null || vin.length() != 17) {
            return new Check(vin, false, (char) 0, false);
        }
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            int v = transliterate(vin.charAt(i));
            if (v < 0) {
                return new Check(vin, false, (char) 0, false);
            }
            sum += v * WEIGHTS[i];
        }
        int r = sum % 11;
        char expected = r == 10 ? 'X' : (char) ('0' + r);
        return new Check(vin, true, expected, vin.charAt(8) == expected);
    }

    /** The numeric value of a VIN character, or -1 if it may not appear in a VIN. */
    static int transliterate(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        switch (c) {
            case 'A': case 'J':
                return 1;
            case 'B': case 'K': case 'S':
                return 2;
            case 'C': case 'L': case 'T':
                return 3;
            case 'D': case 'M': case 'U':
                return 4;
            case 'E': case 'N': case 'V':
                return 5;
            case 'F': case 'W':
                return 6;
            case 'G': case 'P': case 'X':
                return 7;
            case 'H': case 'Y':
                return 8;
            case 'R': case 'Z':
                return 9;
            default:
                return -1; // I, O, Q, lower case and everything else
        }
    }
}
