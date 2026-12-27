package com.obddroid.utils;

/**
 * The Keys column of the vPIC Pattern table. A key describes positions 4-8 of the VIN and, after a
 * '|', positions 10-17, always from the first of them on; positions it does not reach may be anything.
 * '*' stands for any character and [..] for one of a set, which may hold ranges such as 0-9.
 */
final class VinKey {

    static final int NO_MATCH = -1;

    private VinKey() {
    }

    /** How many positions of the VIN the key settles, or {@link #NO_MATCH} if it is not for this VIN. */
    static int match(String key, String vin) {
        int bar = key.indexOf('|');
        if (bar < 0) {
            return matchPart(key, vin.substring(3, 8));
        }
        int first = matchPart(key.substring(0, bar), vin.substring(3, 8));
        int second = matchPart(key.substring(bar + 1), vin.substring(9));
        return first == NO_MATCH || second == NO_MATCH ? NO_MATCH : first + second;
    }

    private static int matchPart(String key, String text) {
        int settled = 0;
        int position = 0;
        int i = 0;
        while (i < key.length()) {
            if (position == text.length()) {
                return NO_MATCH;
            }
            char c = text.charAt(position++);
            int end = key.charAt(i) == '[' ? key.indexOf(']', i) : -1;
            if (end > 0) {
                if (!inSet(key.substring(i + 1, end), c)) {
                    return NO_MATCH;
                }
                settled++;
                i = end + 1;
            } else {
                if (key.charAt(i) != '*') {
                    if (key.charAt(i) != c) {
                        return NO_MATCH;
                    }
                    settled++;
                }
                i++;
            }
        }
        return settled;
    }

    private static boolean inSet(String set, char c) {
        for (int i = 0; i < set.length(); i++) {
            if (i + 2 < set.length() && set.charAt(i + 1) == '-') {
                if (c >= set.charAt(i) && c <= set.charAt(i + 2)) {
                    return true;
                }
                i += 2;
            } else if (set.charAt(i) == c) {
                return true;
            }
        }
        return false;
    }
}
