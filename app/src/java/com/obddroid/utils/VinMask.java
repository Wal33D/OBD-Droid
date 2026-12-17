package com.obddroid.utils;

/**
 * Masks a VIN before it goes into logcat. Release builds keep {@code Log.i/w/e}, so a full VIN
 * there would identify the user's car to anything that can read the log.
 */
public final class VinMask {

    private VinMask() {
    }

    /**
     * Keeps only the last four characters, e.g. {@code 1HGBH41JXMN109186 -> ***9186}.
     * A null or shorter value comes back as {@code ***}.
     */
    public static String mask(String vin) {
        if (vin == null) {
            return "***";
        }
        String trimmed = vin.trim();
        if (trimmed.length() <= 4) {
            return "***";
        }
        return "***" + trimmed.substring(trimmed.length() - 4);
    }
}
