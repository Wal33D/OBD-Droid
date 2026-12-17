package com.obddroid.legacybridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.ecu.EcuDataItem;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;
import com.obddroid.obd.ObdProt;

import org.junit.After;
import org.junit.Test;

import java.util.Collections;

/** Custom values handed to the old engine and their readings forwarded back (obd-7ba.4). */
public class LegacyCustomValuesTest {

    private static CustomValue boost() {
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF180, "value")
                .label("Boost")
                .mnemonic("custom_boost_221234")
                .unitMetric("kPa")
                .decimals(1)
                .range(Double.NaN, 300)
                .pollPeriodMillis(500)
                .formula("(A*256+B)/10")
                .build();
        return new CustomValue(d, "221234");
    }

    @After
    public void tearDown() {
        LegacyCustomValues.apply(Collections.<CustomValue>emptyList());
        LinkService.get().values().clear(0x01); // not ANY: clear(ANY) throws (bead filed by obd-7ba.4)
    }

    @Test
    public void aCustomValueBecomesAnOldEngineItem() {
        EcuDataItem item = LegacyCustomValues.toItem(boost());
        assertEquals(0x221234, item.pv.get(EcuDataPv.FID_PID));
        assertEquals("Boost", item.pv.get(EcuDataPv.FID_DESCRIPT));
        assertEquals("custom_boost_221234", item.pv.get(EcuDataPv.FID_MNEMONIC));
        assertEquals("%.1f", item.pv.get(EcuDataPv.FID_FORMAT));
        assertEquals("kPa", item.pv.getUnits());
    }

    @Test
    public void theFormulaReadsBytesAToD() {
        LegacyFormulaConversion c = new LegacyFormulaConversion("Boost", "(A*256+B)/10", "kPa");
        assertEquals(25.8, c.memToPhys(0x01020000L).doubleValue(), 1e-9);
        assertEquals("kPa", c.getUnits());
    }

    @Test
    public void readingsReachTheReservedKeyAndApplyReplacesTheList() {
        assertEquals(1, LegacyCustomValues.apply(Collections.singletonList(boost())));
        EcuDataPv pv = ObdProt.PidPvs.getTyped("CUSTOM_221234");
        assertNotNull("the item is in the old engine's live data list", pv);

        pv.put(EcuDataPv.FID_VALUE, Double.valueOf(25.8));

        DecodedValue v = LinkService.get().values().latest(0x01, 0xF180, "value");
        assertNotNull(v);
        assertEquals(25.8, v.value(), 1e-9);
        assertEquals("Boost", v.name());
        assertEquals("kPa", v.unit());
        assertTrue("nothing under the request's own number", LinkService.get().values().values(0x01, 0x34).isEmpty());

        LegacyCustomValues.apply(Collections.<CustomValue>emptyList());
        assertFalse(ObdProt.PidPvs.containsKey("CUSTOM_221234"));
        assertNull(LegacyCustomValues.definitionFor(pv));
    }
}
