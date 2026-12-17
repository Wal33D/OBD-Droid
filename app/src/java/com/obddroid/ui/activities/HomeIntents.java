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
     * @param action the intent's action, or null
     * @param linkUp true while a connection is open or opening, or the demo runs
     */
    static Action actionFor(String action, boolean linkUp) {
        if (ACTION_USB_ATTACHED.equals(action) && !linkUp) {
            return Action.OFFER_USB_CONNECT;
        }
        return Action.NOTHING;
    }
}
