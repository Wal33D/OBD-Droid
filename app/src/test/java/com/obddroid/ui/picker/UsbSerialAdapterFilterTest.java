package com.obddroid.ui.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.hoho.android.usbserial.driver.Ch34xSerialDriver;
import com.hoho.android.usbserial.driver.Cp21xxSerialDriver;
import com.hoho.android.usbserial.driver.FtdiSerialDriver;
import com.hoho.android.usbserial.driver.ProlificSerialDriver;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * The USB attach filter, {@code res/xml/obddroid_usb_serial_adapters.xml} (docs/ui-spec.md 9.2):
 * Android offers OBD-Droid for a plugged-in adapter only when the filter lists its chip.
 */
public class UsbSerialAdapterFilterTest {

    private static final String FILTER = "src/main/res/xml/obddroid_usb_serial_adapters.xml";
    private static final int PROLIFIC = 0x067B;

    /** The {@code usb-device} elements of the filter, in file order. */
    private static List<Element> devices() throws Exception {
        File xml = new File(FILTER);
        assertTrue("filter file not found from " + new File(".").getAbsolutePath(), xml.isFile());
        Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).getDocumentElement();
        assertEquals("resources", root.getTagName());
        NodeList nodes = root.getElementsByTagName("usb-device");
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static String id(int vendor, int product) {
        return String.format(Locale.ROOT, "%04X:%04X", vendor, product);
    }

    /** Every vendor and product pair in the filter, as {@code VVVV:PPPP}. */
    private static List<String> listedChips() throws Exception {
        List<String> out = new ArrayList<>();
        for (Element e : devices()) {
            if (e.hasAttribute("vendor-id")) {
                out.add(id(Integer.decode(e.getAttribute("vendor-id")), Integer.decode(e.getAttribute("product-id"))));
            }
        }
        return out;
    }

    /** The PL2303 family as Prolific and the usb-serial library's example filter publish it. */
    @Test
    public void everyPl2303ChipIsListed() throws Exception {
        Map<String, Integer> chips = new LinkedHashMap<>();
        chips.put("PL2303 (HX, HXD, TA)", 0x2303);
        chips.put("PL2303GC", 0x23A3);
        chips.put("PL2303GB", 0x23B3);
        chips.put("PL2303GT", 0x23C3);
        chips.put("PL2303GL", 0x23D3);
        chips.put("PL2303GE", 0x23E3);
        chips.put("PL2303GS", 0x23F3);
        List<String> listed = listedChips();
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Integer> chip : chips.entrySet()) {
            if (!listed.contains(id(PROLIFIC, chip.getValue()))) {
                missing.add(chip.getKey() + " " + id(PROLIFIC, chip.getValue()));
            }
        }
        assertTrue("not in the filter: " + missing, missing.isEmpty());
    }

    /**
     * The filter lists every chip in the tables of the bundled library's drivers for FTDI,
     * Silicon Labs, WCH and Prolific chips, so a library update that adds a chip shows up here.
     * CDC-ACM adapters are matched by their device class, not by this table.
     */
    @Test
    public void everyChipOfTheBundledVendorDriversIsListed() throws Exception {
        Map<String, Map<Integer, int[]>> tables = new LinkedHashMap<>();
        tables.put("FTDI", FtdiSerialDriver.getSupportedDevices());
        tables.put("Silicon Labs", Cp21xxSerialDriver.getSupportedDevices());
        tables.put("WCH", Ch34xSerialDriver.getSupportedDevices());
        tables.put("Prolific", ProlificSerialDriver.getSupportedDevices());
        List<String> listed = listedChips();
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, int[]>> table : tables.entrySet()) {
            assertFalse(table.getKey() + " driver has no chips", table.getValue().isEmpty());
            for (Map.Entry<Integer, int[]> vendor : table.getValue().entrySet()) {
                for (int product : vendor.getValue()) {
                    if (!listed.contains(id(vendor.getKey(), product))) {
                        missing.add(table.getKey() + " " + id(vendor.getKey(), product));
                    }
                }
            }
        }
        assertTrue("driven by the library but not in the filter: " + missing, missing.isEmpty());
    }

    /** Each entry names a vendor and product in the makers' hex form, or a device class; none twice. */
    @Test
    public void entriesAreWellFormedAndListedOnce() throws Exception {
        List<String> seen = new ArrayList<>();
        for (Element e : devices()) {
            String entry;
            if (e.hasAttribute("class")) {
                assertFalse("a class entry names no chip", e.hasAttribute("vendor-id") || e.hasAttribute("product-id"));
                entry = "class " + Integer.parseInt(e.getAttribute("class"));
            } else {
                String vendor = e.getAttribute("vendor-id");
                String product = e.getAttribute("product-id");
                assertTrue("vendor-id " + vendor, vendor.matches("0x[0-9A-F]{4}"));
                assertTrue("product-id " + product + " of " + vendor, product.matches("0x[0-9A-F]{4}"));
                entry = vendor + ":" + product;
            }
            assertFalse(entry + " is listed twice", seen.contains(entry));
            seen.add(entry);
        }
        assertTrue("CDC-ACM adapters are matched by class 2: " + seen, seen.contains("class 2"));
    }
}
