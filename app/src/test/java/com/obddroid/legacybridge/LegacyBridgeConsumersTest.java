package com.obddroid.legacybridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import com.obddroid.common.ProcessVariables.PvChangeEvent;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.custompid.CustomPid;
import com.obddroid.custompid.CustomPidAdapter;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.ecu.EcuInfo;
import com.obddroid.ecu.EcuManager;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;
import com.obddroid.obd.ObdProt;
import com.obddroid.services.CsvLoggingService;

import org.junit.Test;

import java.util.List;

/**
 * OBD-Droid's own code moved onto the value store, fed by the old engine through the bridge
 * (obd-7ba.4): custom PIDs as definitions, EcuManager on Mode 9 values, CSV columns and cells.
 */
public class LegacyBridgeConsumersTest {

    private static CustomPid boost() {
        CustomPid pid = new CustomPid("Boost", "221234", "(A*256+B)/10", "kPa");
        pid.setDescription("Manifold boost");
        pid.setVehicleMake("Subaru");
        pid.setMaxValue(300);
        pid.setUpdatePeriod(500);
        return pid;
    }

    // ---- custom PIDs ---------------------------------------------------------------------------

    @Test
    public void aCustomPidBecomesACustomDefinition() {
        CustomValue v = CustomPidAdapter.toCustomValue(boost(), 0xF180);
        ValueDefinition d = v.definition();

        assertEquals("221234", v.request());
        assertSame(ValueDefinition.Source.CUSTOM, d.source());
        assertEquals(0x01, d.service());
        assertEquals(0xF180, d.pid());
        assertEquals(CustomPidAdapter.FIELD, d.field());
        assertEquals("Boost", d.label());
        assertEquals("Manifold boost", d.description());
        assertEquals("custom_subaru_boost_221234", d.mnemonic());
        assertEquals("kPa", d.unitMetric());
        assertEquals(1, d.decimals());
        assertEquals(0.0, d.min(), 0.0);
        assertEquals(300.0, d.max(), 0.0);
        assertEquals(500L, d.pollPeriodMillis());
        assertEquals("(A*256+B)/10", d.formula());
    }

    @Test
    public void theStoreAcceptsTheCustomDefinitionAndItsValues() {
        ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(0));
        store.register(CustomPidAdapter.toCustomValue(boost(), 0xF1FF).definition());
        store.publish(0x01, 0xF1FF, CustomPidAdapter.FIELD, 25.8, null);
        assertEquals(25.8, store.latest(0x01, 0xF1FF, CustomPidAdapter.FIELD).value(), 0.0);
    }

    @Test
    public void customDecimalsFollowTheUnit() {
        CustomPid pid = boost();
        pid.setUnits("rpm");
        assertEquals(0, CustomPidAdapter.toCustomValue(pid, 0xF180).definition().decimals());
        pid.setUnits(null);
        assertEquals(2, CustomPidAdapter.toCustomValue(pid, 0xF180).definition().decimals());
    }

    @Test
    public void badHexAndUnreservedPidsAreRefused() {
        CustomPid bad = boost();
        bad.setPidHex("zz");
        try {
            CustomPidAdapter.toCustomValue(bad, 0xF180);
            fail("bad hex accepted");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            CustomPidAdapter.toCustomValue(boost(), 0x0C);
            fail("a standard PID accepted for a custom value");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    // ---- EcuManager ----------------------------------------------------------------------------

    @Test
    @SuppressWarnings("deprecation")
    public void anEcuNameFromTheOldEngineNamesAnEcu() {
        EcuManager manager = EcuManager.getInstance();
        manager.clear();
        java.util.Map<Integer, com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo> oneNamelessEcu =
                java.util.Collections.singletonMap(0x7E8, new com.obddroid.services.EcuDiscoveryService.EcuDiscoveryInfo(0x7E8));
        manager.updateFromDiscoveryData(oneNamelessEcu);
        manager.startListening();
        try {
            EcuDataPv name = new EcuDataPv();
            name.put(EcuDataPv.FID_PID, Integer.valueOf(0x0A));
            name.put(EcuDataPv.FID_DESCRIPT, "ECU name");
            name.put(EcuDataPv.FID_VALUE, "ECM\u0000-EngineControl");
            ObdProt.VidPvs.put(0x0A, name, PvChangeEvent.PV_MODIFIED);

            List<EcuInfo> ecus = manager.getEcuList();
            assertEquals(1, ecus.size());
            assertEquals("ECM-EngineControl", ecus.get(0).getName());

            manager.stopListening();
            manager.clear();
            manager.updateFromDiscoveryData(oneNamelessEcu);
            LinkService.get().values().put(DecodedValue.computed(0x09, 0x0A, "value", "ECU name", "", 0,
                    Double.NaN, "TCM"));
            ecus = manager.getEcuList();
            assertEquals(1, ecus.size());
            assertEquals("not listening any more", null, ecus.get(0).getName());
        } finally {
            manager.stopListening();
            manager.clear();
            ObdProt.VidPvs.clear();
            LinkService.get().values().clear(0x09);
        }
    }

    // ---- CSV logging ---------------------------------------------------------------------------

    @Test
    public void csvColumnsUseTheMnemonicThenTheNameThenThePid() {
        ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(0));
        DecodedValue rpm = DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 900, null);
        assertEquals(store.definition(0x01, 0x0C, "value").mnemonic(), CsvLoggingService.columnName(store, rpm));

        store.register(CustomPidAdapter.toCustomValue(boost(), 0xF180).definition());
        DecodedValue custom = DecodedValue.computed(0x01, 0xF180, "value", "Boost", "kPa", 1, 25.8, null);
        assertEquals("custom_subaru_boost_221234", CsvLoggingService.columnName(store, custom));

        DecodedValue named = DecodedValue.computed(0x01, 0x14, "o2_b1s1_v", "O2 voltage", "V", 3, 0.45, null);
        assertEquals("O2 voltage", CsvLoggingService.columnName(store, named));
        DecodedValue bare = DecodedValue.computed(0x01, 0x14, "o2_b1s1_v", null, "V", 3, 0.45, null);
        assertEquals("PID_20", CsvLoggingService.columnName(store, bare));
    }

    @Test
    public void csvCellsUseTheDecimalsOrTheText() {
        assertEquals("25.8", CsvLoggingService.formatValue(
                DecodedValue.computed(0x01, 0xF180, "value", "Boost", "kPa", 1, 25.8, null)));
        assertEquals("900", CsvLoggingService.formatValue(
                DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 900, null)));
        assertEquals("OPEN", CsvLoggingService.formatValue(
                DecodedValue.computed(0x01, 0x03, "fuel1", "Fuel system", "", 0, Double.NaN, "OPEN")));
    }
}
