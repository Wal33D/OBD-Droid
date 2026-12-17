package com.obddroid.link;

/**
 * Link events. Called on the link's I/O thread, never the UI thread; UI code must post to the
 * main thread (spec section 10).
 */
public interface LinkListener {

    /** The link state changed. */
    void onStateChanged(LinkState previous, LinkState current);

    /**
     * One initialisation step finished (spec C3, 4.2).
     *
     * @param step the step number of spec 4.2 (1–13)
     * @param command the command sent, or null for steps that send none
     * @param outcome a short outcome: {@code ok}, {@code unsupported}, {@code skipped},
     *     {@code failed} or a status word
     */
    void onInitStep(int step, String command, String outcome);
}
