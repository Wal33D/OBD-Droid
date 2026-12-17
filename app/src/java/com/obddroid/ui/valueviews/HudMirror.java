package com.obddroid.ui.valueviews;

/**
 * Whether the head-up display is drawn mirrored (docs/ui-spec.md 3.4, UI-HUD-02). On by default,
 * so the reflection in the windscreen reads the right way round; the screen's menu flips it to
 * read the phone directly.
 */
public final class HudMirror {

    private boolean mirrored = true;

    public boolean isMirrored() {
        return mirrored;
    }

    /** Flips mirroring and returns the new state. */
    public boolean toggle() {
        mirrored = !mirrored;
        return mirrored;
    }

    public void setMirrored(boolean mirrored) {
        this.mirrored = mirrored;
    }
}
