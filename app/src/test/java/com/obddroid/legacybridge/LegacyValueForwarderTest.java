package com.obddroid.legacybridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.common.ProcessVariables.ProcessVar;
import com.obddroid.common.ProcessVariables.PvChangeEvent;
import com.obddroid.common.ProcessVariables.TypedPvList;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;

import org.junit.Before;
import org.junit.Test;

/** The old engine's value lists forwarded into a value store (obd-7ba.4). */
public class LegacyValueForwarderTest {

    private ValueStore store;
    private TypedPvList<Object, ProcessVar> live;
    private TypedPvList<Object, ProcessVar> vehicleInfo;

    @Before
    public void setUp() {
        store = new ValueStore(PidTable.standard(), new VirtualClock(1000));
        live = new TypedPvList<>();
        vehicleInfo = new TypedPvList<>();
        new LegacyValueForwarder(0x01, store).attach(live);
        new LegacyValueForwarder(0x09, store).attach(vehicleInfo);
    }

    private static EcuDataPv pv(int pid, String label, String mnemonic, String units, String format) {
        EcuDataPv pv = new EcuDataPv();
        pv.put(EcuDataPv.FID_PID, Integer.valueOf(pid));
        pv.put(EcuDataPv.FID_DESCRIPT, label);
        if (mnemonic != null) {
            pv.put(EcuDataPv.FID_MNEMONIC, mnemonic);
        }
        pv.put(EcuDataPv.FID_UNITS, units);
        pv.put(EcuDataPv.FID_FORMAT, format);
        pv.put(EcuDataPv.FID_VALUE, Float.valueOf(0f)); // the old engine's placeholder
        return pv;
    }

    @Test
    public void valueChangesArriveUnderThePidTableKey() {
        EcuDataPv rpm = pv(0x0C, "Engine RPM", "ENGINE_RPM", "rpm", "%.0f");
        live.put("0C", rpm);
        assertNull("the placeholder is not a value", store.latest(0x01, 0x0C, "value"));

        rpm.put(EcuDataPv.FID_VALUE, Float.valueOf(1500f));

        DecodedValue v = store.latest(0x01, 0x0C, "value");
        assertNotNull(v);
        assertEquals(1500.0, v.value(), 0.0);
        assertEquals("Engine RPM", v.name());
        assertEquals("rpm", v.unit());
        assertEquals(0, v.decimals());
        assertNull(v.text());
    }

    @Test
    public void pidsWithSeveralFieldsUseTheOldMnemonic() {
        EcuDataPv o2 = pv(0x14, "O2 B1S1 voltage", "O2_B1S1_V", "V", "%.3f");
        live.put("14", o2);
        o2.put(EcuDataPv.FID_VALUE, Float.valueOf(0.45f));

        DecodedValue v = store.latest(0x01, 0x14, "o2_b1s1_v");
        assertNotNull(v);
        assertEquals(0.45, v.value(), 1e-6);
        assertEquals(3, v.decimals());
    }

    @Test
    public void pvsPutAsModifiedArriveWithTheirText() {
        EcuDataPv name = pv(0x0A, "ECU name", null, "", null);
        name.put(EcuDataPv.FID_VALUE, "ECM-EngineControl");
        vehicleInfo.put(0x0A, name, PvChangeEvent.PV_MODIFIED);

        DecodedValue v = store.latest(0x09, 0x0A, LegacyValueForwarder.DEFAULT_FIELD);
        assertNotNull(v);
        assertFalse(v.hasNumber());
        assertEquals("ECM-EngineControl", v.text());
        assertEquals("ECU name", v.name());
    }

    @Test
    public void aPvAttachedEarlierStillForwards() {
        EcuDataPv speed = pv(0x0D, "Vehicle speed", "VEHICLE_SPEED", "km/h", "%.0f");
        live.put("0D", speed);
        live.put("0D", speed); // a second put merges into the stored PV
        speed.put(EcuDataPv.FID_VALUE, Float.valueOf(42f));
        assertEquals(42.0, store.latest(0x01, 0x0D, "value").value(), 0.0);
    }

    @Test
    public void clearingTheListClearsTheService() {
        EcuDataPv rpm = pv(0x0C, "Engine RPM", "ENGINE_RPM", "rpm", "%.0f");
        live.put("0C", rpm);
        rpm.put(EcuDataPv.FID_VALUE, Float.valueOf(800f));
        EcuDataPv name = pv(0x0A, "ECU name", null, "", null);
        name.put(EcuDataPv.FID_VALUE, "ECM");
        vehicleInfo.put(0x0A, name, PvChangeEvent.PV_MODIFIED);

        live.clear();

        assertTrue(store.values(0x01, ValueStore.ANY).isEmpty());
        assertEquals(1, store.values(0x09, ValueStore.ANY).size());
    }

    @Test
    public void syntheticItemsAboveFfAreNotForwarded() {
        EcuDataPv gps = pv(0xF100, "GPS latitude", "GPS_LAT", "deg", "%.6f");
        live.put("F100.0.0", gps);
        gps.put(EcuDataPv.FID_VALUE, Float.valueOf(52.1f));
        assertTrue(store.values(ValueStore.ANY, ValueStore.ANY).isEmpty());
    }

    @Test
    public void decimalsComeFromThePrintfFormat() {
        assertEquals(2, LegacyValueForwarder.decimals("%.2f"));
        assertEquals(1, LegacyValueForwarder.decimals("%5.1f"));
        assertEquals(0, LegacyValueForwarder.decimals("%d"));
        assertEquals(0, LegacyValueForwarder.decimals(null));
    }
}
