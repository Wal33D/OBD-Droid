package com.obddroid.services;

import android.util.Log;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.utils.Futures;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * On-demand ECU discovery through Mode 9: asks every ECU for its calibration IDs (INFOTYPE 04),
 * CVNs (06) and name (0A) over the active link, and groups the answers by ECU address.
 *
 * <p>Used by the ECU Modules page (EcuListActivity) and the full scan's fresh discovery stage.
 * It only reads; nothing else in the app depends on it.
 */
public class EcuDiscoveryService {
    private static final String TAG = "EcuDiscoveryService";

    /** Per request; three requests stay inside the callers' 15 second wait. */
    private static final long REQUEST_TIMEOUT_MILLIS = 4_000L;

    private static final int[] INFO_TYPES = {
        VehicleInfo.CALIBRATION_ID, VehicleInfo.CVN, VehicleInfo.ECU_NAME
    };

    private final Map<Integer, EcuDiscoveryInfo> discoveredEcus = new HashMap<>();
    private CompletableFuture<Map<Integer, EcuDiscoveryInfo>> currentDiscovery;
    private final AtomicBoolean isDiscovering = new AtomicBoolean(false);

    /**
     * ECU information discovered via Mode 9
     */
    public static class EcuDiscoveryInfo {
        public final int address;
        public String name;
        public String calibrationId;
        public String calibrationId2;
        public String cvn;

        public EcuDiscoveryInfo(int address) {
            this.address = address;
        }

        @Override
        public String toString() {
            return String.format("ECU 0x%X: name=%s, calId=%s, calId2=%s, cvn=%s",
                address, name, calibrationId, calibrationId2, cvn);
        }
    }

    /**
     * Discover the ECUs that answer Mode 9, with their calibration IDs, CVN and name.
     *
     * <p>Returns immediately; the requests run on a background thread.
     *
     * @return CompletableFuture that completes with map of ECU address → info
     */
    public CompletableFuture<Map<Integer, EcuDiscoveryInfo>> discoverEcus() {
        if (isDiscovering.get()) {
            Log.w(TAG, "Discovery already in progress");
            return currentDiscovery;
        }

        LinkService links = LinkService.get();
        if (!links.isVehicleReachable()) {
            Log.e(TAG, "No vehicle connection - cannot discover ECUs");
            return Futures.failed(new IllegalStateException("No vehicle connection"));
        }
        ObdLink link = links.link();

        currentDiscovery = new CompletableFuture<>();
        discoveredEcus.clear();
        isDiscovering.set(true);
        CompletableFuture<Map<Integer, EcuDiscoveryInfo>> discovery = currentDiscovery;

        new Thread(() -> {
            try {
                Log.i(TAG, "========== ECU DISCOVERY START ==========");
                for (int infoType : INFO_TYPES) {
                    collect(link, infoType);
                }

                Log.i(TAG, "========== ECU DISCOVERY COMPLETE ==========");
                Log.i(TAG, "Discovered " + discoveredEcus.size() + " ECUs:");
                for (EcuDiscoveryInfo info : discoveredEcus.values()) {
                    Log.i(TAG, "  " + info.toString());
                }

                discovery.complete(new HashMap<>(discoveredEcus));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                discovery.completeExceptionally(e);
            } catch (Exception e) {
                Log.e(TAG, "ECU discovery failed: " + e.getMessage(), e);
                discovery.completeExceptionally(e);
            } finally {
                isDiscovering.set(false);
            }
        }, "ECU-Discovery-Thread").start();

        return discovery;
    }

    /** Asks every ECU for one INFOTYPE and files each answer under its ECU address. */
    private void collect(ObdLink link, int infoType) throws InterruptedException {
        ObdResult<List<VehicleInfo>> result;
        try {
            result = LinkRequests.await(cb -> link.vehicleInfo(infoType, cb), REQUEST_TIMEOUT_MILLIS);
        } catch (TimeoutException e) {
            Log.w(TAG, String.format("INFOTYPE %02X: no answer in time", infoType));
            return;
        }
        if (!result.isOk() || result.value() == null) {
            Log.i(TAG, String.format("INFOTYPE %02X: %s", infoType, result.error()));
            return;
        }

        for (VehicleInfo answer : result.value()) {
            int address = answer.ecu();
            if (address < 0) {
                // Without an address the answer cannot be matched to a module
                Log.w(TAG, String.format("INFOTYPE %02X answer without ECU address skipped", infoType));
                continue;
            }
            List<String> items = answer.items();
            if (items.isEmpty()) {
                continue;
            }
            EcuDiscoveryInfo info = getOrCreate(address);
            switch (infoType) {
                case VehicleInfo.CALIBRATION_ID:
                    info.calibrationId = items.get(0);
                    if (items.size() > 1) {
                        info.calibrationId2 = items.get(1);
                    }
                    break;
                case VehicleInfo.CVN:
                    info.cvn = items.get(0);
                    break;
                case VehicleInfo.ECU_NAME:
                    info.name = items.get(0);
                    break;
                default:
                    break;
            }
        }
    }

    private EcuDiscoveryInfo getOrCreate(int ecuAddress) {
        return discoveredEcus.computeIfAbsent(ecuAddress, EcuDiscoveryInfo::new);
    }

    /**
     * Check if discovery is currently in progress
     */
    public boolean isDiscovering() {
        return isDiscovering.get();
    }
}
