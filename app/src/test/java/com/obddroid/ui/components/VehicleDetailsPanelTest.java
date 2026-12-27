package com.obddroid.ui.components;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.widget.LinearLayout;

import com.obddroid.link.decode.Units;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.utils.VehicleData;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class VehicleDetailsPanelTest {

    private static List<VehicleInfo> answer(int infoType, int... payload) {
        return VehicleInfoDecoder.decode(infoType,
                Collections.singletonList(EcuMessage.of(0x7E8, payload)), true);
    }

    @Test
    public void inUsePerformanceCountersGiveMonitoringConditionsAndIgnitions() {
        List<VehicleInfo> mode9 = answer(VehicleInfo.IPT_SPARK,
                0x49, 0x08, 0x03, 0x00, 0x10, 0x01, 0x2C, 0x00, 0x05);

        List<String[]> counters = VehicleDetailsPanel.systemCounters(mode9);

        assertEquals(2, counters.size());
        assertArrayEquals(new String[]{"OBD Monitoring Conditions Encountered", "16"}, counters.get(0));
        assertArrayEquals(new String[]{"Ignition Counter", "300"}, counters.get(1));
    }

    @Test
    public void otherInfoTypesGiveNoCounters() {
        List<VehicleInfo> mode9 = new ArrayList<>(answer(VehicleInfo.VIN,
                0x49, 0x02, 0x01, '1', 'H', 'G', 'B', 'H', '4', '1', 'J', 'X', 'M', 'N', '1', '0', '9', '1', '8', '6'));

        assertTrue(VehicleDetailsPanel.systemCounters(mode9).isEmpty());
        assertTrue(VehicleDetailsPanel.systemCounters(null).isEmpty());
    }

    /** obd-18it: the decoder gives US units, the rows follow the Units setting. */
    @Test
    public void topSpeedFollowsTheUnitSystem() {
        VehicleData vehicle = new VehicleData();
        vehicle.topSpeed = "100";
        assertRows(vehicle, Units.UnitSystem.METRIC, "Top Speed=161 km/h");
        assertRows(vehicle, Units.UnitSystem.IMPERIAL, "Top Speed=100 mph");
        assertEquals("100", vehicle.topSpeed);
    }

    @Test
    public void wheelbaseFollowsTheUnitSystem() {
        VehicleData vehicle = new VehicleData();
        vehicle.wheelBase = "110.2";
        assertRows(vehicle, Units.UnitSystem.METRIC, "Wheelbase=2799 mm");
        assertRows(vehicle, Units.UnitSystem.IMPERIAL, "Wheelbase=110.2 inches");
        assertEquals("110.2", vehicle.wheelBase);
    }

    @Test
    public void curbWeightFollowsTheUnitSystem() {
        VehicleData vehicle = new VehicleData();
        vehicle.curbWeight = "3500";
        assertRows(vehicle, Units.UnitSystem.METRIC, "Curb Weight=1588 kg");
        assertRows(vehicle, Units.UnitSystem.IMPERIAL, "Curb Weight=3500 lbs");
        assertEquals("3500", vehicle.curbWeight);
    }

    @Test
    public void textThatIsNotANumberHasNoUnit() {
        VehicleData vehicle = new VehicleData();
        vehicle.wheelBase = "Requires internet"; // what VINDecoder fills in offline
        for (Units.UnitSystem system : Units.UnitSystem.values()) {
            assertRows(vehicle, system, "Wheelbase=Requires internet");
        }
    }

    /** obd-15s6: a wrong check digit was only logged. */
    @Test
    public void aVinThatFailsItsCheckSaysSo() {
        VehicleData vehicle = new VehicleData();
        vehicle.vin = "TESTVN00200000001"; // invented
        assertRows(vehicle, Units.UnitSystem.METRIC, "VIN=TESTVN00200000001");
        vehicle.vin = "TESTVN00300000001";
        vehicle.decodeNote = "1 - Check Digit";
        assertRows(vehicle, Units.UnitSystem.METRIC, "VIN=TESTVN00300000001 (check digit does not match)",
                "Decoder Note=1 - Check Digit");
    }

    /** obd-u6jy: it read "1.5L (Requires internetcc)". */
    @Test
    public void displacementLeavesOutWhatRequiresInternet() {
        VehicleData vehicle = new VehicleData();
        vehicle.displacementL = "1.5";
        vehicle.displacementCC = "Requires internet";
        assertRows(vehicle, Units.UnitSystem.METRIC, "Displacement=1.5L");
        vehicle.displacementCC = "1498";
        assertRows(vehicle, Units.UnitSystem.METRIC, "Displacement=1.5L (1498cc)");
    }

    /** The rows with a value that the panel draws for the vehicle. */
    private static void assertRows(VehicleData vehicle, Units.UnitSystem system, String... expected) {
        List<String> rows = new ArrayList<>();
        new VehicleDetailsPanel(new LinearLayout(null)) {
            @Override
            void addSectionHeader(String title) {
            }

            @Override
            void addVehicleTypeHero(String emoji, String bodyClass) {
            }

            @Override
            void addRow(String label, String value) {
                if (value != null) {
                    rows.add(label + "=" + value);
                }
            }
        }.render(vehicle, null, system);
        assertEquals(Arrays.asList(expected), rows);
    }
}
