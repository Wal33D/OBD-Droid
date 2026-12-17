package com.obddroid.ui.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.elm.ElmProtocol;

import org.junit.Test;

import java.util.List;

/** The picker's saved values and the settings dialog's choice lists (ui-spec 3.7). */
public class PickerSettingsTest {

    @Test
    public void defaultsWhenNothingIsSaved() {
        PickerSettings s = PickerSettings.inMemory();
        assertEquals(0, s.protocolNumber());
        assertEquals(PickerSettings.DEFAULT_BAUD, s.baudRate());
        assertFalse(s.secureBluetooth());
        assertFalse(s.immersive());
    }

    @Test
    public void protocolIsStoredAsTheDecimalStringCallersRead() {
        PickerSettings.MapBackend b = new PickerSettings.MapBackend();
        PickerSettings s = new PickerSettings(b);
        s.setProtocolNumber(6);
        assertEquals("6", b.values.get(PickerSettings.KEY_PROTOCOL));
        assertEquals(6, s.protocolNumber());

        b.putString(PickerSettings.KEY_PROTOCOL, "junk");
        assertEquals(0, s.protocolNumber());
    }

    @Test
    public void baudIsStoredAsAString() {
        PickerSettings.MapBackend b = new PickerSettings.MapBackend();
        PickerSettings s = new PickerSettings(b);
        s.setBaudRate(115200);
        assertEquals("115200", b.values.get(PickerSettings.KEY_BAUD));
        assertEquals(115200, s.baudRate());
    }

    @Test
    public void protocolChoicesFollowTheElmProtocolNumbers() {
        List<String> labels = AdapterSettingsDialog.protocolLabels();
        ElmProtocol[] all = ElmProtocol.values();
        assertEquals(all.length, labels.size());
        for (int n = 0; n < all.length; n++) {
            // position n must be ATSP n: 0-9 then A, B, C
            assertEquals(Character.toUpperCase(Character.forDigit(n, 16)), all[n].code());
        }
        assertEquals(ElmProtocol.AUTO.displayName(), labels.get(0));
    }

    @Test
    public void anUnlistedSavedBaudStaysSelectable() {
        List<Integer> known = AdapterSettingsDialog.baudChoices(38400);
        assertEquals(PickerSettings.BAUD_CHOICES.length, known.size());
        List<Integer> odd = AdapterSettingsDialog.baudChoices(4800);
        assertEquals(Integer.valueOf(4800), odd.get(0));
        assertTrue(odd.contains(38400));
    }

    @Test
    public void obdNamesAreRecognised() {
        assertTrue(PickerRow.looksLikeObdAdapter("OBDII"));
        assertTrue(PickerRow.looksLikeObdAdapter("V-LINK"));
        assertTrue(PickerRow.looksLikeObdAdapter("ELM327 v1.5"));
        assertFalse(PickerRow.looksLikeObdAdapter("Headset"));
        assertFalse(PickerRow.looksLikeObdAdapter(null));
    }
}
