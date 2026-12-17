package com.obddroid.ui.model;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueKey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The string form of a {@link ValueKey}, used wherever the app stores or passes a key: display
 * preferences, recording files, intent extras and settings (docs/ui-spec.md 2.3, 2.4).
 *
 * <p>The form is {@link ValueKey#toString()}: service and PID in hex, the field, and
 * {@code @ECU} in hex when the key names an ECU, for example {@code 01/0C/rpm} or
 * {@code 01/05/temp@7E8}. A field that itself ends in {@code @} plus hex digits cannot be told
 * apart from an ECU suffix; no table field does.
 */
public final class ValueKeys {

    private ValueKeys() {
    }

    /** The stored form of a key. */
    public static String format(ValueKey key) {
        return key.toString();
    }

    /**
     * Reads a stored key.
     *
     * @throws IllegalArgumentException if the text is not a key
     */
    public static ValueKey parse(String text) {
        ValueKey key = tryParse(text);
        if (key == null) {
            throw new IllegalArgumentException("not a value key: " + text);
        }
        return key;
    }

    /** Reads a stored key, or returns null if the text is not one. */
    public static ValueKey tryParse(String text) {
        if (text == null) {
            return null;
        }
        int first = text.indexOf('/');
        int second = first < 0 ? -1 : text.indexOf('/', first + 1);
        if (first <= 0 || second <= first + 1 || second == text.length() - 1) {
            return null;
        }
        Integer service = hex(text.substring(0, first));
        Integer pid = hex(text.substring(first + 1, second));
        if (service == null || pid == null) {
            return null;
        }
        String field = text.substring(second + 1);
        int ecu = EcuMessage.UNKNOWN_ECU;
        int at = field.lastIndexOf('@');
        if (at > 0) {
            Integer parsed = hex(field.substring(at + 1));
            if (parsed != null) {
                ecu = parsed;
                field = field.substring(0, at);
            }
        }
        return new ValueKey(service, pid, field, ecu);
    }

    /** Reads stored keys in order, skipping any that do not parse. */
    public static List<ValueKey> parseAll(Collection<String> texts) {
        List<ValueKey> out = new ArrayList<>();
        if (texts == null) {
            return out;
        }
        for (String t : texts) {
            ValueKey k = tryParse(t);
            if (k != null) {
                out.add(k);
            }
        }
        return out;
    }

    /** The stored forms of keys, in order. */
    public static ArrayList<String> formatAll(Collection<ValueKey> keys) {
        ArrayList<String> out = new ArrayList<>(keys.size());
        for (ValueKey k : keys) {
            out.add(format(k));
        }
        return out;
    }

    private static Integer hex(String s) {
        if (s.isEmpty() || s.length() > 7) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return null;
            }
        }
        return Integer.parseInt(s, 16);
    }
}
