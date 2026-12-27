package com.obddroid.utils;

import com.obddroid.link.decode.Vin;

/**
 * What the screens say about a VIN that fails its check ({@link Vin.Check#shouldFlag()}). It may have been
 * misread or mistyped. It is shown all the same: a VIN from outside North America need not have a check digit.
 */
public final class VinCheckText {

    private VinCheckText() {
    }

    /** The remark, or null when the VIN passes or there is none. */
    public static String of(String vin) {
        if (vin == null || vin.isEmpty()) {
            return null;
        }
        Vin.Check check = Vin.check(vin);
        if (!check.shouldFlag()) {
            return null;
        }
        return check.wellFormed ? "check digit does not match" : "not a well-formed VIN";
    }

    /** {@code shown}, the VIN or a part of it, with the remark on the whole VIN behind it if there is one. */
    public static String append(String shown, String vin) {
        String remark = of(vin);
        return remark == null ? shown : shown + " (" + remark + ")";
    }
}
