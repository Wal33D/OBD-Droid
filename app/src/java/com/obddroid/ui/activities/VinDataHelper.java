package com.obddroid.ui.activities;

import android.os.Handler;
import android.os.Looper;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.Vin;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.VinMask;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads the VIN and the other vehicle information (Service 09) after an ECU is selected, without
 * opening the Vehicle Info page. Answers go to {@link VehicleManager}.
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

    private static final Handler timeoutHandler = new Handler(Looper.getMainLooper());
    private static Runnable vinTimeoutRunnable = null;

    private VinDataHelper()
    {
        // Utility class
    }

    private static void cancelVinTimeout()
    {
        if (vinTimeoutRunnable != null)
        {
            timeoutHandler.removeCallbacks(vinTimeoutRunnable);
            vinTimeoutRunnable = null;
            log.info("VIN retrieval timeout cancelled");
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

        cancelVinTimeout();

        final Runnable timeout = new Runnable()
        {
            @Override
            public void run()
            {
                log.warning("VIN retrieval timed out after " + VIN_RETRIEVAL_TIMEOUT_MS + "ms");
                if (vinTimeoutRunnable == this)
                {
                    vinTimeoutRunnable = null;
                }
                VehicleManager manager = VehicleManager.getInstance();
                if (manager.getCurrentVIN() == null || manager.getCurrentVIN().isEmpty())
                {
                    manager.handleVINTimeout();
                }
            }
        };
        vinTimeoutRunnable = timeout;

        timeoutHandler.postDelayed(() ->
        {
            // A newer request, or a VIN found meanwhile, replaced this one
            if (vinTimeoutRunnable != timeout)
            {
                return;
            }
            VehicleManager.getInstance().clearVehicleInfo();

            ObdLink link = LinkService.get().link();
            log.info("Requesting VIN (Service 09 INFOTYPE 02)");
            link.vehicleInfo(VehicleInfo.VIN, result -> onVinResult(link, result));

            timeoutHandler.postDelayed(timeout, VIN_RETRIEVAL_TIMEOUT_MS);
        }, REQUEST_DELAY_MS);
    }

    private static void onVinResult(ObdLink link, ObdResult<List<VehicleInfo>> result)
    {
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

            cancelVinTimeout();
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

        readOtherInfo(link);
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

    /** Reads the other supported INFOTYPEs one after the other. */
    private static void readOtherInfo(ObdLink link)
    {
        link.discoverSupported(SERVICE_VEHICLE_INFO, result ->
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
            readInfoTypes(link, types, 0);
        });
    }

    private static void readInfoTypes(ObdLink link, List<Integer> types, int index)
    {
        if (index >= types.size())
        {
            return;
        }
        int type = types.get(index);
        link.vehicleInfo(type, result ->
        {
            if (result.isOk())
            {
                VehicleManager.getInstance().addVehicleInfo(result.value());
            }
            else
            {
                log.info(String.format("Mode 9 INFOTYPE %02X failed: %s", type, result.error()));
            }
            readInfoTypes(link, types, index + 1);
        });
    }
}
