package com.obddroid.ui.activities;

/**
 * What an intent that reaches the main screen asks for (docs/ui-spec.md 3.1, "Reached from").
 * The launcher and the notifications of the logging and scan services only bring the screen to
 * the front; they never touch the connection.
 */
final class HomeIntents {

    /** android.hardware.usb.action.USB_DEVICE_ATTACHED. */
    static final String ACTION_USB_ATTACHED = "android.hardware.usb.action.USB_DEVICE_ATTACHED";

    enum Action {
        /** Show the screen as it is. */
        NOTHING,
        /** A USB adapter was plugged in: offer to connect to it. */
        OFFER_USB_CONNECT
    }

    private HomeIntents() {
    }

    /**
     * Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY: the system set it because the task was reopened
     * from the recent apps list, which starts the screen with the task's first intent again.
     */
    static final int FLAG_LAUNCHED_FROM_HISTORY = 0x00100000;

    /**
     * Whether the intent a screen is created with has reached the screen before. The system hands
     * the same intent to every new instance: after a configuration change (font size, rotation),
     * after the process was killed in the background, and when the task is reopened from the
     * recent apps list. Only the first delivery is a request; the others are replays.
     * <p>
     * An intent that arrives at the running screen (onNewIntent) is always a first delivery.
     *
     * @param screenRestored true when the screen is created from saved state
     * @param intentFlags the intent's flags
     */
    static boolean isSeenBefore(boolean screenRestored, int intentFlags) {
        return screenRestored || (intentFlags & FLAG_LAUNCHED_FROM_HISTORY) != 0;
    }

    /**
     * @param action the intent's action, or null
     * @param seenBefore true for a replay of an intent that was handled already, see
     *                   {@link #isSeenBefore}
     * @param linkUp true while a connection is open or opening, or the demo runs
     */
    static Action actionFor(String action, boolean seenBefore, boolean linkUp) {
        if (ACTION_USB_ATTACHED.equals(action) && !seenBefore && !linkUp) {
            return Action.OFFER_USB_CONNECT;
        }
        return Action.NOTHING;
    }
}
