package com.obddroid.ui.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

/**
 * What the main screen asks the picker to start with (docs/ui-spec.md 3.1 "Reached from", 3.7):
 * the usual picker, or the picker for a USB adapter that was just plugged in. Device names are
 * made up.
 */
public class PickerRequestTest {

    private static final String DEVICE = "/dev/bus/usb/002/003";

    @Test
    public void theUsualPickerCarriesNoExtrasAndStartsOnBluetooth() {
        PickerRequest usual = PickerRequest.usual();
        assertTrue(usual.extras().isEmpty());
        assertEquals(PickerTab.BLUETOOTH, usual.tab());
        assertNull(usual.usbDevice());

        PickerRequest read = PickerRequest.fromExtras(null, null, false);
        assertEquals(PickerTab.BLUETOOTH, read.tab());
        assertNull(read.usbDevice());
    }

    @Test
    public void aPluggedInAdapterAsksForTheUsbTabAndThatDevice() {
        PickerRequest attached = PickerRequest.attachedUsb(DEVICE);
        assertEquals(PickerTab.USB, attached.tab());
        assertEquals(DEVICE, attached.usbDevice());

        Map<String, String> extras = attached.extras();
        assertEquals(Arrays.asList("picker_start_tab", "picker_choose_usb"), new ArrayList<>(extras.keySet()));
        assertEquals("USB", extras.get(PickerRequest.EXTRA_START_TAB));
        assertEquals(DEVICE, extras.get(PickerRequest.EXTRA_CHOOSE_USB));

        PickerRequest read = PickerRequest.fromExtras("USB", DEVICE, false);
        assertEquals(PickerTab.USB, read.tab());
        assertEquals(DEVICE, read.usbDevice());
    }

    @Test
    public void anAttachWithoutADeviceNameAsksForTheUsbTabOnly() {
        for (String name : new String[] {null, "", "  "}) {
            PickerRequest attached = PickerRequest.attachedUsb(name);
            assertEquals(PickerTab.USB, attached.tab());
            assertNull(attached.usbDevice());
            assertEquals(1, attached.extras().size());
            assertEquals("USB", attached.extras().get(PickerRequest.EXTRA_START_TAB));
        }
    }

    @Test
    public void aPickerRestoredFromSavedStateKeepsTheTabAndDropsTheDevice() {
        PickerRequest read = PickerRequest.fromExtras("USB", DEVICE, true);
        assertEquals(PickerTab.USB, read.tab());
        assertNull(read.usbDevice());
    }

    @Test
    public void aDeviceIsChosenOnlyOnTheUsbTabAndUnknownTabsMeanTheUsualOne() {
        PickerRequest network = PickerRequest.fromExtras("NETWORK", DEVICE, false);
        assertEquals(PickerTab.NETWORK, network.tab());
        assertNull(network.usbDevice());

        PickerRequest unknown = PickerRequest.fromExtras("SERIAL", DEVICE, false);
        assertEquals(PickerTab.BLUETOOTH, unknown.tab());
        assertNull(unknown.usbDevice());

        assertEquals(PickerTab.BLUETOOTH, PickerRequest.fromExtras("usb", DEVICE, false).tab());
    }
}
