package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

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

/** obd-w78: which addresses the ECU list takes from the link and from an ECU scan. */
public class EcuManagerTest {

    private final EcuManager manager = EcuManager.getInstance();
    private final List<Integer> discovered = new ArrayList<>();
    private final EcuManager.EcuManagerListener listener = new EcuManager.EcuManagerListener() {
        @Override
        public void onEcuDiscovered(EcuInfo ecu) {
            discovered.add(ecu.getAddress());
        }

        @Override
        public void onEcuUpdated(EcuInfo ecu) {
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

    private List<Integer> listed() {
        List<Integer> out = new ArrayList<>();
        for (EcuInfo ecu : manager.getEcuList()) {
            out.add(ecu.getAddress());
        }
        return out;
    }
}
