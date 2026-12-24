package com.obddroid.ui.valueviews;

import android.view.MotionEvent;

import com.obddroid.ui.widgets.ControlsAutoHide;

/**
 * What a touch does on a screen whose controls hide themselves (docs/ui-spec.md 3.10): any touch
 * shows the controls and starts the delay again, and the tap that brings hidden controls back
 * does only that. Such a tap is swallowed whole, from its first finger down to the last finger
 * up, so it cannot also press the Back arrow that has just appeared under it. A touch that
 * starts while the controls show is passed on as usual.
 *
 * <p>Works on the action numbers of the touch events, so it runs in a JVM test. Use it from the
 * main thread, with every event of the window in order.
 */
final class RevealTap {

    private final ControlsAutoHide autoHide;
    /** True from the down that showed the controls until that gesture's up or cancel. */
    private boolean swallowing;

    RevealTap(ControlsAutoHide autoHide) {
        if (autoHide == null) {
            throw new NullPointerException("autoHide is required");
        }
        this.autoHide = autoHide;
    }

    /**
     * Takes the next touch event, given by its masked action ({@link MotionEvent#getActionMasked()}).
     * Returns true when the event belongs to the tap that brought the controls back and must not
     * be passed on.
     */
    boolean swallows(int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            boolean wasHidden = autoHide.isHidden();
            autoHide.onUserInteraction();
            // swallowed only if this touch is what showed them (nothing shows while stopped)
            swallowing = wasHidden && !autoHide.isHidden();
            return swallowing;
        }
        boolean swallow = swallowing;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            swallowing = false;
        }
        return swallow;
    }
}
