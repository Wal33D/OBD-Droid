package com.obddroid.ui.model;

import android.content.Context;

import com.obddroid.link.value.ValueKey;

import java.nio.charset.StandardCharsets;

/**
 * The colour of every value (docs/ui-spec.md 2.5): the list paints the value text in it, the
 * chart draws the value's line and legend entry in it, the gauge tints its scale in it.
 *
 * <p>Without a user choice a value gets a colour from a fixed palette of {@link #size()} colours
 * picked to read well on the app's dark background. The choice comes from a stable hash of the
 * key's stored form ({@link ValueKeys#format}), so the same value gets the same colour on every
 * run and every device. A colour stored in the {@link DisplayPreferencesStore} wins over the
 * palette.
 */
public final class ValuePalette {

    /** The palette, ARGB. OBD-Droid's own choice of light, saturated tones for a dark background. */
    private static final int[] COLOURS = {
        0xFF4FC3F7, // sky blue
        0xFFFFB74D, // amber
        0xFF81C784, // green
        0xFFE57373, // coral red
        0xFFBA68C8, // orchid
        0xFFFFF176, // lemon
        0xFF4DB6AC, // teal
        0xFFF06292, // rose
        0xFFAED581, // lime green
        0xFF7986CB, // periwinkle
        0xFFFF8A65, // salmon
        0xFF4DD0E1, // cyan
        0xFFDCE775, // chartreuse
        0xFF9575CD, // lavender
        0xFFBCAAA4, // sand
        0xFF90CAF9, // pale blue
    };

    private static ValuePalette shared;

    private final DisplayPreferencesStore preferences;

    /** @param preferences where user colour choices are kept, or null for palette colours only */
    public ValuePalette(DisplayPreferencesStore preferences) {
        this.preferences = preferences;
    }

    /** The app's palette, over {@link DisplayPreferencesStore#shared}. */
    public static synchronized ValuePalette shared(Context context) {
        if (shared == null) {
            shared = new ValuePalette(DisplayPreferencesStore.shared(context));
        }
        return shared;
    }

    /** The colour to draw a value in: the user's choice, else the palette colour. ARGB. */
    public int colourFor(ValueKey key) {
        if (preferences != null) {
            Integer chosen = preferences.get(key).colour();
            if (chosen != null) {
                return chosen;
            }
        }
        return paletteColourFor(key);
    }

    /** The palette colour of a value, ignoring any user choice. ARGB. */
    public static int paletteColourFor(ValueKey key) {
        return COLOURS[paletteIndexFor(key)];
    }

    /** The position of a value's palette colour, 0 to {@link #size()} - 1. */
    public static int paletteIndexFor(ValueKey key) {
        return (int) ((stableHash(ValueKeys.format(key)) & 0xFFFFFFFFL) % COLOURS.length);
    }

    /** How many colours the palette has. */
    public static int size() {
        return COLOURS.length;
    }

    /** The palette colour at a position. ARGB. */
    public static int colourAt(int index) {
        return COLOURS[index];
    }

    /** A copy of the palette, in order. ARGB. */
    public static int[] colours() {
        return COLOURS.clone();
    }

    /**
     * FNV-1a over the UTF-8 bytes: fixed by its definition, unlike {@link Object#hashCode()},
     * which no contract keeps stable across releases.
     */
    static int stableHash(String text) {
        int h = 0x811C9DC5;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xFF;
            h *= 0x01000193;
        }
        return h;
    }
}
