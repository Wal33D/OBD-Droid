package com.obddroid.ui.activities;

import android.os.Handler;
import android.os.Looper;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.Vin;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.VinMask;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads the VIN and the other vehicle information (Service 09) after an ECU is selected, without
 * opening the Vehicle Info page. Answers go to {@link VehicleManager}.
 * <p>
 * A request belongs to the connection it was started on. Once that connection has ended, or a newer
 * request or connection has begun, its delayed send, its timeout and its late answers do nothing.
 */
final class VinDataHelper
{
    private static final Logger log = Logger.getLogger(VinDataHelper.class.getName());

    /** Time allowed for the VIN after the request is sent. */
    private static final long VIN_RETRIEVAL_TIMEOUT_MS = 15000;

    /** Time the ECU gets after selection before the first request. */
    private static final long REQUEST_DELAY_MS = 3000;

    private static final int SERVICE_VEHICLE_INFO = 0x09;

    /** INFOTYPEs read after the VIN, when the vehicle supports them. */
    private static final int[] OTHER_INFO_TYPES = {
        VehicleInfo.CALIBRATION_ID,
        VehicleInfo.CVN,
        VehicleInfo.ECU_NAME,
        VehicleInfo.IPT_SPARK,
        VehicleInfo.IPT_COMPRESSION,
    };

    /** One run of {@link #triggerVinRetrieval}: its delayed send and its timeout. */
    private static final class Request
    {
        final Runnable send = () -> sendVinRequest(this);
        final Runnable timeout = () -> onVinTimeout(this);
        /** The VIN was asked for a second time, after an adapter reset. */
        boolean askedAgain = false;
    }

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /** The request of this connection, also after its VIN part is over; null when there is none. */
    private static Request current = null;

    /** Drops the request when its connection ends, whether or not a screen is in front. */
    private static final ObdLink.Listener linkListener = new ObdLink.Listener()
    {
        @Override
        public void onConnectionState(ConnectionState state)
        {
            if (current != null && endsRequest(state, isDemoRunning()))
            {
                log.info("Connection " + state + ": VIN request dropped");
                dropRequest();
            }
        }
    };

    private VinDataHelper()
    {
        // Utility class
    }

    /**
     * Whether a request may still send, time out or deliver an answer: it is the latest one and its
     * link is up. The link is asked as well as listened to, because it changes state at once while
     * its event waits in the main thread's queue, possibly behind the failed answer.
     */
    static boolean isWanted(Object request, Object latest, ConnectionState state, boolean demoRunning)
    {
        return request != null && request == latest && (demoRunning || state == ConnectionState.CONNECTED);
    }

    /**
     * Whether a connection event ends the request: the connection is over, or another one opens.
     * The demo has no connection events of its own; one heard while it runs is left over from the
     * adapter connection before it.
     */
    static boolean endsRequest(ConnectionState event, boolean demoRunning)
    {
        return !demoRunning && (event == ConnectionState.OFFLINE || event == ConnectionState.CONNECTING);
    }

    /**
     * Whether to send a Service 09 request once more: the adapter reset itself instead of answering,
     * so nothing is known about the vehicle yet. The engine has initialised the adapter again by the
     * time it reports this. Only once, so an adapter that keeps resetting is not asked over and over.
     */
    static boolean shouldAskAgain(ObdError error, boolean askedAgain)
    {
        return error == ObdError.ADAPTER_RESET && !askedAgain;
    }

    private static boolean isDemoRunning()
    {
        ObdLink link = LinkService.get().current();
        return link != null && link.isDemoRunning();
    }

    private static boolean isWanted(Request request)
    {
        return isWanted(request, current, LinkService.get().state(), isDemoRunning());
    }

    private static void dropRequest()
    {
        if (current != null)
        {
            handler.removeCallbacks(current.send);
            handler.removeCallbacks(current.timeout);
            current = null;
        }
    }

    /**
     * Requests the VIN and the other Service 09 data in the background, unless the VIN and the
     * Service 09 data are both already known on this connection (a new connection starts by
     * forgetting them, see {@link HomeSession#startConnection}). Call on the main thread.
     */
    static void triggerVinRetrieval()
    {
        VehicleManager vm = VehicleManager.getInstance();
        String currentVin = vm.getCurrentVIN();
        boolean hasMode9Data = vm.hasVehicleInfo();

        // Ask again when the VIN is missing, or when it is cached but the Service 09 data is not
        if (currentVin != null && !currentVin.isEmpty() && hasMode9Data)
        {
            return;
        }
        log.info("ECU selected, requesting Mode 9 data (VIN cached: " +
                (currentVin != null && !currentVin.isEmpty()) +
                ", Mode 9 data present: " + hasMode9Data + ")");

        dropRequest();
        LinkService.get().addListener(linkListener); // added once, however often this runs
        current = new Request();
        handler.postDelayed(current.send, REQUEST_DELAY_MS);
    }

    private static void sendVinRequest(Request request)
    {
        if (!isWanted(request))
        {
            return;
        }
        VehicleManager.getInstance().clearVehicleInfo();
        askForVin(request, LinkService.get().link());
    }

    private static void askForVin(Request request, ObdLink link)
    {
        log.info("Requesting VIN (Service 09 INFOTYPE 02)");
        // Before the request, so that an answer always finds the timeout to cancel
        handler.postDelayed(request.timeout, VIN_RETRIEVAL_TIMEOUT_MS);
        link.vehicleInfo(VehicleInfo.VIN, result -> onVinResult(request, link, result));
    }

    /** No answer in time. The request stays the latest one: a late VIN on this connection counts. */
    private static void onVinTimeout(Request request)
    {
        if (!isWanted(request))
        {
            return;
        }
        log.warning("VIN retrieval timed out after " + VIN_RETRIEVAL_TIMEOUT_MS + "ms");
        VehicleManager vm = VehicleManager.getInstance();
        if (vm.getCurrentVIN() == null || vm.getCurrentVIN().isEmpty())
        {
            vm.handleVINTimeout();
        }
    }

    private static void onVinResult(Request request, ObdLink link, ObdResult<List<VehicleInfo>> result)
    {
        handler.removeCallbacks(request.timeout);
        if (!isWanted(request))
        {
            log.info("VIN answer of an ended connection or replaced request dropped");
            return;
        }
        if (shouldAskAgain(result.error(), request.askedAgain))
        {
            log.info("The adapter reset itself during the VIN request, asking once more");
            request.askedAgain = true;
            askForVin(request, link);
            return;
        }
        VehicleManager vm = VehicleManager.getInstance();
        try
        {
            String vin = null;
            if (result.isOk())
            {
                vm.addVehicleInfo(result.value());
                vin = firstVin(result.value());
            }
            else
            {
                log.info("VIN request failed: " + result.error());
            }

            if (vin != null)
            {
                Vin.Check check = Vin.check(vin);
                if (check.shouldFlag())
                {
                    log.warning("VIN " + VinMask.mask(vin) + " fails its check (well formed: " + check.wellFormed + ")");
                }
                if (!vin.equals(vm.getCurrentVIN()))
                {
                    log.info("VIN DETECTED from Mode 9: " + VinMask.mask(vin));
                    vm.setVIN(vin);
                }
            }
            else if (vm.getCurrentVIN() == null || vm.getCurrentVIN().isEmpty())
            {
                log.info("No VIN from the vehicle - Mode 9 may not be supported");
                vm.handleVINTimeout();
            }
        }
        catch (RuntimeException e)
        {
            log.log(Level.WARNING, "Error handling the VIN answer", e);
        }

        readOtherInfo(() -> isWanted(request), link);
    }

    /** The first 17-character VIN among the answers, trimmed, or null. */
    static String firstVin(List<VehicleInfo> answers)
    {
        if (answers == null)
        {
            return null;
        }
        for (VehicleInfo info : answers)
        {
            String text = info.infoType() == VehicleInfo.VIN ? info.text() : null;
            if (text != null && text.trim().length() == 17)
            {
                return text.trim();
            }
        }
        return null;
    }

    /**
     * Sends a request, and once more if the adapter resets during it ({@link #shouldAskAgain}).
     * The callback gets the last answer, on the main thread like every answer of the link, or
     * nothing once the request is no longer wanted.
     */
    private static <T> void askAcrossReset(BooleanSupplier wanted, Consumer<ObdLink.Callback<ObdResult<T>>> ask,
                                           boolean askedAgain, ObdLink.Callback<ObdResult<T>> callback)
    {
        ask.accept(result ->
        {
            if (!wanted.getAsBoolean())
            {
                return;
            }
            if (shouldAskAgain(result.error(), askedAgain))
            {
                log.info("The adapter reset itself during a Mode 9 request, asking once more");
                askAcrossReset(wanted, ask, true, callback);
                return;
            }
            callback.onResult(result);
        });
    }

    /** Reads the other supported INFOTYPEs one after the other, while the VIN request is wanted. */
    static void readOtherInfo(BooleanSupplier wanted, ObdLink link)
    {
        VinDataHelper.<SupportedPids>askAcrossReset(wanted,
                callback -> link.discoverSupported(SERVICE_VEHICLE_INFO, callback), false, result ->
        {
            if (!result.isOk())
            {
                log.info("Mode 9 support list unavailable: " + result.error());
                return;
            }
            SupportedPids supported = result.value();
            List<Integer> types = new ArrayList<>();
            for (int type : OTHER_INFO_TYPES)
            {
                if (supported.isSupported(type))
                {
                    types.add(type);
                }
            }
            readInfoTypes(wanted, link, types, 0);
        });
    }

    private static void readInfoTypes(BooleanSupplier wanted, ObdLink link, List<Integer> types, int index)
    {
        if (index >= types.size())
        {
            return;
        }
        int type = types.get(index);
        VinDataHelper.<List<VehicleInfo>>askAcrossReset(wanted,
                callback -> link.vehicleInfo(type, callback), false, result ->
        {
            if (result.isOk())
            {
                VehicleManager.getInstance().addVehicleInfo(result.value());
            }
            else
            {
                log.info(String.format("Mode 9 INFOTYPE %02X failed: %s", type, result.error()));
            }
            readInfoTypes(wanted, link, types, index + 1);
        });
    }
}
