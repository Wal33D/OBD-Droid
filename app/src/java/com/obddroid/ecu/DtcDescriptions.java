package com.obddroid.ecu;

/**
 * Looks up what a diagnostic trouble code means (protocol-spec 7.2): code in, description out.
 * The data behind it can be replaced without touching the callers.
 */
public interface DtcDescriptions {

    /** Answers no code; used until the app installs its database. */
    DtcDescriptions NONE = code -> null;

    /**
     * @param code a code such as {@code P0133}
     * @return its description, or null when the code is unknown
     */
    String describe(String code);

    /**
     * What a code means on the cars of one maker.
     *
     * @param make the car's make as the VIN decoder names it, or null when it is not known
     * @return the text from this maker's own list, or null when that list is not there or does not
     *         have the code; never the generic text
     */
    default String describeForMake(String code, String make) {
        return null;
    }

    /** The descriptions the app uses: see {@link #install(DtcDescriptions)}. */
    static DtcDescriptions current() {
        return Installed.descriptions;
    }

    /** Sets the descriptions {@link #current()} returns; null resets to {@link #NONE}. */
    static void install(DtcDescriptions descriptions) {
        Installed.descriptions = descriptions != null ? descriptions : NONE;
    }

    /** Holder for the installed instance (interfaces cannot hold mutable state). */
    final class Installed {
        private static volatile DtcDescriptions descriptions = NONE;

        private Installed() {
        }
    }
}
