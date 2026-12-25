package com.obddroid.custompid;

import com.obddroid.link.elm.Hex;
import com.obddroid.link.value.ValueStore;

import java.util.Locale;

/**
 * The request of a custom PID, as the user typed it, and whether the link sends it. One rule for
 * the link (CustomValuePoller, which reads the custom values), for the editor (CustomPidManager)
 * and for the conversion to a custom value (CustomPidAdapter), so the editor refuses what the
 * link would refuse and can say why, and nothing the link sends is stopped earlier.
 *
 * <p>The link only sends read requests: 2 to 7 bytes in hex, service 01, 02, 09, 21 or 22, and
 * never a PID number that is reserved for custom and sensor values.
 */
public final class CustomPidRequest {

    /** The longest request: what fits a single CAN frame [ISO 15765-2]. */
    private static final int MAX_REQUEST_BYTES = 7;

    private CustomPidRequest() {
    }

    /**
     * The request to send for what the user typed: hex digits, upper case, no spaces.
     *
     * @throws IllegalArgumentException with the reason, if the request must not be sent
     */
    public static String wireRequest(String typed) {
        String request = Hex.compact(typed == null ? "" : typed.trim());
        int[] bytes = Hex.parseBytes(request);
        if (bytes == null || bytes.length < 2 || bytes.length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("request \"" + typed + "\" is not 2 to "
                    + MAX_REQUEST_BYTES + " bytes in hex, service byte first");
        }
        int service = bytes[0];
        if (service != 0x01 && service != 0x02 && service != 0x09 && service != 0x21 && service != 0x22) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "service %02X is not a read request (01, 02, 09, 21, 22)", service));
        }
        if (bytes.length == 3 && ValueStore.isReserved(service, (bytes[1] << 8) | bytes[2])) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "PID %02X%02X is reserved for custom and sensor values", bytes[1], bytes[2]));
        }
        return request;
    }

    /** Why the link does not send this request, or null if it sends it. */
    public static String refusal(String typed) {
        try {
            wireRequest(typed);
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }
}
