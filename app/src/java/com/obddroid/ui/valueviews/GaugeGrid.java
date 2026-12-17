package com.obddroid.ui.valueviews;

/** How many gauges sit side by side (docs/ui-spec.md 3.3, UI-DASH-05). */
public final class GaugeGrid {

    /** Landscape screens at least this wide (dp) get a third column. */
    static final int WIDE_LANDSCAPE_DP = 1100;
    /** Portrait screens at least this wide (dp), such as tablets, get a second column. */
    static final int WIDE_PORTRAIT_DP = 720;

    private GaugeGrid() {
    }

    /** One column in portrait and two in landscape; more on wide screens. */
    public static int columns(int widthDp, boolean landscape) {
        if (landscape) {
            return widthDp >= WIDE_LANDSCAPE_DP ? 3 : 2;
        }
        return widthDp >= WIDE_PORTRAIT_DP ? 2 : 1;
    }
}
