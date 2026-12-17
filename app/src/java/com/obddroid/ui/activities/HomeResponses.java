package com.obddroid.ui.activities;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;

/**
 * What the main screen does with a failed request (docs/ui-spec.md 3.1, negative responses).
 * The decision for a negative response is {@link MainConnectionState#nrcAction}; this class
 * carries it out through a {@link Screen}.
 */
final class HomeResponses {

    /** OBD services the decision distinguishes [SAE J1979]. */
    static final int SERVICE_CURRENT_DATA = 0x01;
    static final int SERVICE_TEST_CONTROL = 0x08;
    static final int SERVICE_VEHICLE_INFO = 0x09;

    /** What a response can lead to on screen. */
    interface Screen {
        /** The footer reports the VIN as unavailable; the request ends. */
        void vinUnavailable();

        /** Test Control is not supported: say so and go back to the cards. */
        void testControlUnsupported();

        /** The vehicle refused a request with this response code. */
        void showRefusal(int nrc);

        /** A request failed for another reason. */
        void showError(ObdError error);
    }

    private HomeResponses() {
    }

    /**
     * The action for a failed result of a request to a service; SHOW for anything that is not a
     * negative response.
     */
    static MainConnectionState.NrcAction actionFor(ObdResult<?> result, int service) {
        if (result == null || result.error() != ObdError.NEGATIVE_RESPONSE) {
            return MainConnectionState.NrcAction.SHOW;
        }
        return MainConnectionState.nrcAction(result.nrc(), service);
    }

    /**
     * Carries out what a failed result means.
     *
     * @return the action taken
     */
    static MainConnectionState.NrcAction handle(ObdResult<?> result, int service, Screen screen) {
        MainConnectionState.NrcAction action = actionFor(result, service);
        switch (action) {
            case VIN_UNSUPPORTED:
                screen.vinUnavailable();
                break;
            case TEST_CONTROL_UNSUPPORTED:
                screen.testControlUnsupported();
                break;
            case IGNORE:
                break;
            case SHOW:
            default:
                if (result != null && result.error() == ObdError.NEGATIVE_RESPONSE) {
                    screen.showRefusal(result.nrc());
                } else {
                    screen.showError(result != null ? result.error() : null);
                }
                break;
        }
        return action;
    }
}
