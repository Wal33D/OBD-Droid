package com.obddroid.utils;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

/**
 * The user's choice "Decode VIN online" (obd-78m3). On, a VIN goes to NHTSA for more details about the
 * car; off, the phone looks the car up in its own database only. {@link NhtsaVINDecoder} asks here
 * before every request, so no caller can send a VIN past the switch.
 */
public final class OnlineVinDecoding {

    /** Switch in the default preferences. */
    public static final String KEY = "decode_vin_online";

    /** What holds while nothing is stored: on a new install, and after an update from a version without the switch. */
    public static final boolean DEFAULT = true;

    /** Why a car has no details when the switch is off and the phone's own database did not give them. */
    public static final String OFF_MESSAGE =
            "Online VIN decoding is off, and the phone could not look up this car by itself";

    private OnlineVinDecoding() {
    }

    public static boolean isOn(Context context) {
        return isOn(PreferenceManager.getDefaultSharedPreferences(context));
    }

    static boolean isOn(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean(KEY, DEFAULT);
    }
}
