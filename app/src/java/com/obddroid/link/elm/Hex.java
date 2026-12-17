package com.obddroid.link.elm;

import java.util.Locale;

/** Hex text helpers for adapter lines. Bytes are carried as {@code int} values 0–255. */
public final class Hex {

    private Hex() {
    }

    /** Uppercase, with spaces and tabs removed. */
    public static String compact(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != ' ' && c != '\t') {
                sb.append(c);
            }
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    public static boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
    }

    /** True if every character is a hex digit and there is at least one. */
    public static boolean isHex(String compact) {
        if (compact.isEmpty()) {
            return false;
        }
        for (int i = 0; i < compact.length(); i++) {
            if (!isHexDigit(compact.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Parses a payload line with or without spaces ({@code "41 0C 1A F8"} or
     * {@code "410C1AF8"}, spec 4.1). Returns null if the text is not an even number of hex
     * digits.
     */
    public static int[] parseBytes(String text) {
        String compact = compact(text);
        if (!isHex(compact) || (compact.length() % 2) != 0) {
            return null;
        }
        int[] out = new int[compact.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = Integer.parseInt(compact.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** Bytes as {@code "41 0C 1A F8"}. */
    public static String format(int[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(byteHex(bytes[i]));
        }
        return sb.toString();
    }

    /** One byte as two uppercase hex digits. */
    public static String byteHex(int value) {
        String s = Integer.toHexString(value & 0xFF).toUpperCase(Locale.ROOT);
        return s.length() == 1 ? "0" + s : s;
    }

    /** {@code bytes[from..to)} as a new array. */
    public static int[] slice(int[] bytes, int from, int to) {
        int[] out = new int[Math.max(0, to - from)];
        System.arraycopy(bytes, from, out, 0, out.length);
        return out;
    }
}
