package com.obddroid.ecu;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Singleton manager for tracking and discovering ECUs in the vehicle.
 * Listens to Mode 9 values in the value store and to the link's ECU addresses to build a
 * comprehensive ECU list.
 * Uses TreeMap for deterministic ECU ordering by address.
 */
public class EcuManager {
    private static final Logger log = Logger.getLogger(EcuManager.class.getName());
    private static EcuManager instance;

    // TreeMap ensures ECUs are always processed in address order (0x7E8, 0x7E9, 0x7EB...)
    private final Map<Integer, EcuInfo> ecuMap = new TreeMap<>();
    private final List<EcuManagerListener> listeners = new ArrayList<>();

    /** Service 09 (vehicle information) in the value store. */
    static final int SERVICE_VEHICLE_INFO = 0x09;

    // ECU addresses reported by the link
    private final ObdLink.Listener ecuAddressListener = new ObdLink.Listener() {
        @Override
        public void onEcuAddresses(Set<Integer> addresses) {
            onEcuAddressChange(addresses);
        }
    };

    // Mode 9 values in the value store
    private final ValueStore.Observer mode9Observer = new ValueStore.Observer() {
        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            processMode9Data(value);
        }
    };

    private boolean isListening = false;
    private ValueStore.Subscription mode9Subscription;

    /**
     * Listener interface for ECU discovery updates
     */
    public interface EcuManagerListener {
        void onEcuDiscovered(EcuInfo ecu);
        void onEcuUpdated(EcuInfo ecu);
    }

    private EcuManager() {
        // Private constructor for singleton
    }

    public static synchronized EcuManager getInstance() {
        if (instance == null) {
            instance = new EcuManager();
        }
        return instance;
    }

    /**
     * Start listening for ECU data
     */
    public synchronized void startListening() {
        if (!isListening) {
            log.info("EcuManager: Starting to listen for ECU data");

            // Listen to Mode 9 values
            mode9Subscription = LinkService.get().values().observe(SERVICE_VEHICLE_INFO, ValueStore.ANY, mode9Observer);
            log.info("EcuManager: Observing Mode 9 values");

            isListening = true;

            // Load any existing Mode 9 data that was already collected
            loadExistingMode9Data();
        }
    }

    /**
     * Load existing Mode 9 data that may have been collected before we started listening
     */
    private void loadExistingMode9Data() {
        try {
            // First, load discovered ECU addresses from the link
            loadEcuAddresses();

            // Then, process Mode 9 values to add names and calibration info
            List<DecodedValue> mode9Values = LinkService.get().values().values(SERVICE_VEHICLE_INFO, ValueStore.ANY);
            if (!mode9Values.isEmpty()) {
                log.info("EcuManager: Loading existing Mode 9 values: " + mode9Values.size());
                for (DecodedValue value : mode9Values) {
                    processMode9Data(value);
                }
                log.info("EcuManager: Finished loading existing Mode 9 data, found " + ecuMap.size() + " ECUs");
            }
        } catch (Exception e) {
            log.warning("EcuManager: Error loading existing Mode 9 data: " + e.getMessage());
        }
    }

    /**
     * Load ECU addresses that were discovered during connection
     */
    private void loadEcuAddresses() {
        try {
            // Listen for future ECU address discoveries
            LinkService.get().addListener(ecuAddressListener);
            log.info("EcuManager: Listening for ECU addresses");

            ObdLink link = LinkService.get().current();
            if (link != null) {
                Set<Integer> ecuAddresses = link.ecuAddresses();
                log.info("EcuManager: Loading " + ecuAddresses.size() + " ECU addresses from the link");
                addEcus(ecuAddresses);
            }
        } catch (Exception e) {
            log.warning("EcuManager: Error loading ECU addresses: " + e.getMessage());
        }
    }

    /**
     * Stop listening for ECU data
     */
    public synchronized void stopListening() {
        if (isListening) {
            log.info("EcuManager: Stopping ECU data listeners");

            if (mode9Subscription != null) {
                mode9Subscription.cancel();
                mode9Subscription = null;
            }
            LinkService.get().removeListener(ecuAddressListener);

            isListening = false;
        }
    }

    /**
     * Clear all discovered ECU data from EcuManager's cache.
     *
     * IMPORTANT: This does NOT clear the link's ECU addresses!
     * Those addresses are the source of truth for ECU discovery and should only be
     * cleared by StateManager during FULL cleanup (Test Control mode).
     *
     * Preserving ecuAddresses allows ECU Modules scanning to work consistently.
     */
    public synchronized void clear() {
        log.info("EcuManager: Clearing ECU map (preserving the link's ECU addresses)");
        ecuMap.clear();

        // NOTE: We deliberately do NOT clear the link's ECU addresses here!
        // Clearing them causes the ECU scan to return inconsistent results (0, then 2, then 3)
        // because EcuDiscoveryService relies on those addresses being stable.
        //
        // The link's ECU addresses should only be cleared by StateManager during FULL cleanup
        // (e.g., when exiting Test Control mode).

        notifyListeners();
    }

    /**
     * Handle ECU addresses reported by the link
     */
    private void onEcuAddressChange(Set<Integer> addresses) {
        log.info("EcuManager: Received ECU addresses: " + addresses);

        addEcus(addresses);
    }

    /**
     * Lists an ECU for each address not listed yet. {@link EcuMessage#UNKNOWN_ECU} stands for a
     * reply without an address, so it is never listed.
     */
    synchronized void addEcus(Set<Integer> addresses) {
        for (int address : addresses) {
            if (address != EcuMessage.UNKNOWN_ECU && !ecuMap.containsKey(address)) {
                EcuInfo ecu = new EcuInfo(address);
                ecuMap.put(address, ecu);
                log.info("EcuManager: Added ECU at address " + ecu.getAddressHex());
                notifyEcuDiscovered(ecu);
            }
        }
    }

    /**
     * Process a single Mode 9 value
     */
    private void processMode9Data(DecodedValue value) {
        try {
            String description = value.name();
            String valueText = value.hasNumber() ? String.valueOf(value.value()) : value.text();

            if (description == null || valueText == null) {
                return;
            }

            String descLower = description.toLowerCase(Locale.ROOT);
            String valueStr = valueText.trim();

            // Name only: the value can be the VIN
            log.fine("EcuManager: Processing Mode 9 data: " + description);

            // ECU Name (PID 0x0A)
            if (descLower.contains("ecu name") || descLower.contains("electronic control")) {
                updateEcuName(valueStr);
            }
            // Calibration ID (PID 0x04)
            else if (descLower.contains("calibration id") || descLower.contains("calib. id")) {
                updateEcuCalibrationId(valueStr);
            }
            // Calibration Verification (PID 0x06)
            else if (descLower.contains("calibration verification") || descLower.contains("cvn")) {
                updateEcuCalibrationVerification(valueStr);
            }
        } catch (Exception e) {
            log.warning("EcuManager: Error processing Mode 9 item: " + e.getMessage());
        }
    }

    /**
     * Sanitize ECU name by removing non-printable characters and cleaning up formatting
     */
    private String sanitizeEcuName(String name) {
        if (name == null) {
            return null;
        }

        // Remove non-printable ASCII characters (keep only 0x20-0x7E)
        StringBuilder cleaned = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (c >= 0x20 && c <= 0x7E) {
                cleaned.append(c);
            }
        }

        // Clean up spacing: replace multiple spaces with single space, preserve dashes
        String result = cleaned.toString()
            .replaceAll("\\s+", " ")  // Multiple spaces → single space
            .replaceAll("-+", "-")     // Multiple dashes → single dash
            .trim();

        return result.isEmpty() ? null : result;
    }

    /**
     * Update ECU name - try to match to known ECU or create new one
     */
    private synchronized void updateEcuName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return;
        }

        // Sanitize the ECU name first
        String sanitized = sanitizeEcuName(name);
        if (sanitized == null || sanitized.isEmpty()) {
            log.warning("EcuManager: ECU name sanitization resulted in empty string: " + name);
            return;
        }

        log.info("EcuManager: Found ECU name: " + sanitized);

        // Try to find an ECU without a name and assign it
        for (EcuInfo ecu : ecuMap.values()) {
            if (ecu.getName() == null) {
                ecu.setName(sanitized);
                ecu.incrementResponseCount();
                log.info("EcuManager: Assigned name '" + sanitized + "' to ECU " + ecu.getAddressHex());
                notifyEcuUpdated(ecu);
                return;
            }
        }

        // If no ECU found, create a new one with unknown address
        // Use a placeholder address (0xFF + index)
        int newAddress = 0xFF00 + ecuMap.size();
        EcuInfo ecu = new EcuInfo(newAddress);
        ecu.setName(sanitized);
        ecu.incrementResponseCount();
        ecuMap.put(newAddress, ecu);
        log.info("EcuManager: Created new ECU with name: " + sanitized);
        notifyEcuDiscovered(ecu);
    }

    /**
     * Update ECU calibration ID
     */
    private synchronized void updateEcuCalibrationId(String calId) {
        if (calId == null || calId.trim().isEmpty()) {
            return;
        }

        log.info("EcuManager: Found Calibration ID: " + calId);

        // Assign to first ECU without calibration ID
        for (EcuInfo ecu : ecuMap.values()) {
            if (ecu.getCalibrationId() == null) {
                ecu.setCalibrationId(calId);
                ecu.incrementResponseCount();
                log.info("EcuManager: Assigned Calibration ID to ECU " + ecu.getAddressHex());
                notifyEcuUpdated(ecu);
                return;
            }
        }
    }

    /**
     * Update ECU calibration verification
     */
    private synchronized void updateEcuCalibrationVerification(String cvn) {
        if (cvn == null || cvn.trim().isEmpty()) {
            return;
        }

        log.info("EcuManager: Found Calibration Verification: " + cvn);

        // Assign to first ECU without CVN
        for (EcuInfo ecu : ecuMap.values()) {
            if (ecu.getCalibrationVerification() == null) {
                ecu.setCalibrationVerification(cvn);
                ecu.incrementResponseCount();
                log.info("EcuManager: Assigned CVN to ECU " + ecu.getAddressHex());
                notifyEcuUpdated(ecu);
                return;
            }
        }
    }

    /**
     * Update ECU data from isolated discovery service results.
     * This method is ONLY called from ECU Modules page (EcuListActivity).
     *
     * IMPORTANT: This uses data collected via EcuDiscoveryService which sends
     * Mode 9 requests with headers enabled, allowing us to match data to specific ECU addresses.
     *
     * @param discoveryData Map of ECU address → discovery info
     */
    public synchronized void updateFromDiscoveryData(Map<Integer, com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo> discoveryData) {
        if (discoveryData == null || discoveryData.isEmpty()) {
            log.info("EcuManager: No discovery data to update");
            return;
        }

        log.info("EcuManager: Updating from discovery data - " + discoveryData.size() + " ECUs discovered");

        for (Map.Entry<Integer, com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo> entry : discoveryData.entrySet()) {
            int address = entry.getKey();
            if (address == EcuMessage.UNKNOWN_ECU) {
                continue; // a reply without an address is not an ECU
            }
            com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo info = entry.getValue();

            // Get or create ECU
            EcuInfo ecu = ecuMap.get(address);
            boolean isNew = (ecu == null);

            if (ecu == null) {
                ecu = new EcuInfo(address);
                ecuMap.put(address, ecu);
                log.info("EcuManager: Created ECU from discovery: " + ecu.getAddressHex());
            }

            // Update with discovered data (only if we have valid data)
            boolean updated = false;

            if (info.name != null && !info.name.trim().isEmpty()) {
                String sanitized = sanitizeEcuName(info.name);
                if (sanitized != null && !sanitized.isEmpty()) {
                    // Only update if different
                    if (!sanitized.equals(ecu.getName())) {
                        ecu.setName(sanitized);
                        updated = true;
                        log.info(String.format("EcuManager: Set ECU %s name: %s", ecu.getAddressHex(), sanitized));
                    }
                }
            }

            if (info.calibrationId != null && !info.calibrationId.trim().isEmpty()) {
                // Only update if different
                if (!info.calibrationId.equals(ecu.getCalibrationId())) {
                    ecu.setCalibrationId(info.calibrationId);
                    updated = true;
                    log.info(String.format("EcuManager: Set ECU %s cal ID: %s", ecu.getAddressHex(), info.calibrationId));
                }
            }

            if (info.calibrationId2 != null && !info.calibrationId2.trim().isEmpty()) {
                // Only update if different
                if (!info.calibrationId2.equals(ecu.getCalibrationId2())) {
                    ecu.setCalibrationId2(info.calibrationId2);
                    updated = true;
                    log.info(String.format("EcuManager: Set ECU %s cal ID 2: %s", ecu.getAddressHex(), info.calibrationId2));
                }
            }

            if (info.cvn != null && !info.cvn.trim().isEmpty()) {
                // Only update if different
                if (!info.cvn.equals(ecu.getCalibrationVerification())) {
                    ecu.setCalibrationVerification(info.cvn);
                    updated = true;
                    log.info(String.format("EcuManager: Set ECU %s CVN: %s", ecu.getAddressHex(), info.cvn));
                }
            }

            if (updated) {
                ecu.incrementResponseCount();
            }

            // Notify listeners
            if (isNew) {
                notifyEcuDiscovered(ecu);
            } else if (updated) {
                notifyEcuUpdated(ecu);
            }
        }

        log.info("EcuManager: Discovery update complete - " + ecuMap.size() + " total ECUs");
    }

    /**
     * Get list of all discovered ECUs
     */
    public synchronized List<EcuInfo> getEcuList() {
        return new ArrayList<>(ecuMap.values());
    }

    /**
     * Get count of discovered ECUs
     */
    public synchronized int getEcuCount() {
        return ecuMap.size();
    }

    /**
     * Add a listener for ECU updates
     */
    public synchronized void addListener(EcuManagerListener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    /**
     * Remove a listener
     */
    public synchronized void removeListener(EcuManagerListener listener) {
        listeners.remove(listener);
    }

    private void notifyEcuDiscovered(EcuInfo ecu) {
        for (EcuManagerListener listener : listeners) {
            try {
                listener.onEcuDiscovered(ecu);
            } catch (Exception e) {
                log.warning("Error notifying listener: " + e.getMessage());
            }
        }
    }

    private void notifyEcuUpdated(EcuInfo ecu) {
        for (EcuManagerListener listener : listeners) {
            try {
                listener.onEcuUpdated(ecu);
            } catch (Exception e) {
                log.warning("Error notifying listener: " + e.getMessage());
            }
        }
    }

    private void notifyListeners() {
        List<EcuInfo> allEcus = getEcuList();
        for (EcuInfo ecu : allEcus) {
            notifyEcuUpdated(ecu);
        }
    }
}
