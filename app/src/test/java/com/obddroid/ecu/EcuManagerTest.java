package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Which addresses the ECU list takes from the link and from an ECU scan (obd-w78), and which ECU
 * a Mode 9 value goes to (obd-5qf).
 */
public class EcuManagerTest {

    private static final String NAME = "ECU name";
    private static final String CALIBRATION_ID = "Calibration ID";
    private static final String CVN = "Calibration verification number";

    private final EcuManager manager = EcuManager.getInstance();
    private final List<Integer> discovered = new ArrayList<>();
    private final List<Integer> updated = new ArrayList<>();
    private final EcuManager.EcuManagerListener listener = new EcuManager.EcuManagerListener() {
        @Override
        public void onEcuDiscovered(EcuInfo ecu) {
            discovered.add(ecu.getAddress());
        }

        @Override
        public void onEcuUpdated(EcuInfo ecu) {
            updated.add(ecu.getAddress());
        }
    };

    @Before
    public void setUp() {
        manager.clear();
        manager.addListener(listener);
    }

    @After
    public void tearDown() {
        manager.removeListener(listener);
        manager.clear();
    }

    @Test
    public void noKnownAddressListsNoEcu() {
        manager.addEcus(Collections.emptySet());
        manager.addEcus(Collections.singleton(EcuMessage.UNKNOWN_ECU));
        assertTrue("listed: " + listed(), listed().isEmpty());
        assertTrue("discovered: " + discovered, discovered.isEmpty());
    }

    @Test
    public void knownAddressesAreListedOnceWithoutTheUnknownOne() {
        manager.addEcus(new LinkedHashSet<>(Arrays.asList(EcuMessage.UNKNOWN_ECU, 0x7E9, 0x7E8)));
        manager.addEcus(Collections.singleton(0x7E8));
        assertEquals(Arrays.asList(0x7E8, 0x7E9), listed());
        assertEquals(Arrays.asList(0x7E9, 0x7E8), discovered);
    }

    /** Addresses that arrive after an empty answer are still listed. */
    @Test
    public void addressesLearnedLaterAreListed() {
        manager.addEcus(Collections.emptySet());
        manager.addEcus(Collections.singleton(0x7E8));
        assertEquals(Collections.singletonList(0x7E8), listed());
    }

    @Test
    public void aScanResultWithoutAnAddressIsNotAnEcu() {
        Map<Integer, EcuDiscoveryInfo> scan = new LinkedHashMap<>();
        scan.put(EcuMessage.UNKNOWN_ECU, new EcuDiscoveryInfo(EcuMessage.UNKNOWN_ECU));
        scan.put(0x7E8, new EcuDiscoveryInfo(0x7E8));
        manager.updateFromDiscoveryData(scan);
        assertEquals(Collections.singletonList(0x7E8), listed());
        assertEquals(Collections.singletonList(0x7E8), discovered);
    }

    /** The reported bug: the name was listed as an ECU at 0xFF00, and again at 0xFF01. */
    @Test
    public void aNameWithoutAnAddressNeverListsAnEcu() {
        mode9(NAME, "ECM-Engine", EcuMessage.UNKNOWN_ECU);
        mode9(NAME, "ECM-Engine", EcuMessage.UNKNOWN_ECU);
        assertTrue("listed: " + listed(), listed().isEmpty());
        assertTrue("discovered: " + discovered, discovered.isEmpty());
    }

    @Test
    public void valuesWithAnAddressGoToThatEcu() {
        manager.addEcus(new LinkedHashSet<>(Arrays.asList(0x7E8, 0x7E9)));
        mode9(NAME, "TCM-Transmission", 0x7E9);
        mode9(CALIBRATION_ID, "CAL-B", 0x7E9);
        mode9(CVN, "0000000B", 0x7E9);
        assertEcu(0x7E8, null, null, null);
        assertEcu(0x7E9, "TCM-Transmission", "CAL-B", "0000000B");
        assertEquals(Arrays.asList(0x7E9, 0x7E9, 0x7E9), updated);
    }

    @Test
    public void aValueFromAnUnlistedAddressListsThatEcu() {
        manager.addEcus(Collections.singleton(0x7E8));
        mode9(NAME, "TCM-Transmission", 0x7E9);
        assertEcu(0x7E8, null, null, null);
        assertEcu(0x7E9, "TCM-Transmission", null, null);
        assertEquals(Arrays.asList(0x7E8, 0x7E9), discovered);
        assertTrue("updated: " + updated, updated.isEmpty());
    }

    @Test
    public void theSameValueAgainChangesNothing() {
        manager.addEcus(Collections.singleton(0x7E8));
        mode9(NAME, "ECM-Engine", 0x7E8);
        mode9(NAME, "ECM-Engine", 0x7E8);
        assertEquals(Collections.singletonList(0x7E8), listed());
        assertEquals(Collections.singletonList(0x7E8), updated);
    }

    @Test
    public void aLoneEcuWithoutANameTakesValuesWithoutAnAddress() {
        manager.addEcus(Collections.singleton(0x7E8));
        mode9(CALIBRATION_ID, "CAL-A", EcuMessage.UNKNOWN_ECU);
        mode9(CVN, "0000000A", EcuMessage.UNKNOWN_ECU);
        mode9(NAME, "ECM-Engine", EcuMessage.UNKNOWN_ECU);
        assertEcu(0x7E8, "ECM-Engine", "CAL-A", "0000000A");
        assertEquals(Collections.singletonList(0x7E8), listed());
    }

    @Test
    public void aLoneEcuKeepsWhatItHasWhenAValueHasNoAddress() {
        manager.addEcus(Collections.singleton(0x7E8));
        mode9(CALIBRATION_ID, "CAL-A", EcuMessage.UNKNOWN_ECU);
        mode9(CALIBRATION_ID, "CAL-B", EcuMessage.UNKNOWN_ECU);
        mode9(NAME, "ECM-Engine", 0x7E8);
        mode9(NAME, "TCM-Transmission", EcuMessage.UNKNOWN_ECU);
        mode9(CVN, "0000000B", EcuMessage.UNKNOWN_ECU);
        assertEcu(0x7E8, "ECM-Engine", "CAL-A", null);
        assertEquals(Collections.singletonList(0x7E8), listed());
    }

    @Test
    public void withTwoEcusAValueWithoutAnAddressGoesToNeither() {
        manager.addEcus(new LinkedHashSet<>(Arrays.asList(0x7E8, 0x7E9)));
        mode9(NAME, "ECM-Engine", EcuMessage.UNKNOWN_ECU);
        mode9(CALIBRATION_ID, "CAL-A", EcuMessage.UNKNOWN_ECU);
        mode9(CVN, "0000000A", EcuMessage.UNKNOWN_ECU);
        assertEcu(0x7E8, null, null, null);
        assertEcu(0x7E9, null, null, null);
        assertEquals(Arrays.asList(0x7E8, 0x7E9), listed());
    }

    /** A dropped value leaves a debug line, and no Mode 9 value is written to the log. */
    @Test
    public void theLogNamesTheDroppedItemButNotItsValue() {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.ALL);
        Logger logger = Logger.getLogger(EcuManager.class.getName());
        Level before = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            mode9(CALIBRATION_ID, "CAL-A", EcuMessage.UNKNOWN_ECU);
            mode9(CVN, "0000000A", EcuMessage.UNKNOWN_ECU);
            mode9(CALIBRATION_ID, "CAL-A", 0x7E8);
            mode9(CVN, "0000000A", 0x7E8);
            EcuDiscoveryInfo scanned = new EcuDiscoveryInfo(0x7E9);
            scanned.calibrationId = "CAL-A";
            scanned.calibrationId2 = "CAL-A2";
            scanned.cvn = "0000000A";
            manager.updateFromDiscoveryData(Collections.singletonMap(0x7E9, scanned));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(before);
        }
        int dropped = 0;
        for (LogRecord record : records) {
            String line = record.getMessage();
            assertFalse(line, line.contains("CAL-A") || line.contains("0000000A"));
            if (line.contains("Dropped")) {
                assertEquals(line, Level.FINE, record.getLevel());
                dropped++;
            }
        }
        assertEquals(2, dropped);
        assertEcu(0x7E9, null, "CAL-A", "0000000A");
    }

    private void mode9(String name, String text, int ecu) {
        manager.processMode9Data(DecodedValue.replayed(EcuManager.SERVICE_VEHICLE_INFO, 0x0A, "value", name, "", 0,
                Double.NaN, text, ecu));
    }

    private void assertEcu(int address, String name, String calibrationId, String cvn) {
        for (EcuInfo ecu : manager.getEcuList()) {
            if (ecu.getAddress() == address) {
                assertEquals(name, ecu.getName());
                assertEquals(calibrationId, ecu.getCalibrationId());
                assertEquals(cvn, ecu.getCalibrationVerification());
                return;
            }
        }
        throw new AssertionError("not listed: " + Integer.toHexString(address) + " in " + listed());
    }

    private List<Integer> listed() {
        List<Integer> out = new ArrayList<>();
        for (EcuInfo ecu : manager.getEcuList()) {
            out.add(ecu.getAddress());
        }
        return out;
    }
}
