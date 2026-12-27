package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.Units;
import com.obddroid.utils.VehicleData;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** obd-wlwr: a VIN decoder section is there when any of its rows is. */
public class VehicleInfoSectionsTest {

    private static final String VIN = "TESTVN00200000001"; // invented, with a check digit that matches

    @Test
    public void batteryElectricCarHasAnEngineSection() {
        VehicleData data = new VehicleData();
        data.fuelTypePrimary = "Electric";
        data.electrificationLevel = "BEV (Battery Electric Vehicle)";
        data.engineBrakeHp = "283";
        assertEquals(Arrays.asList("Engine & Performance",
                "Horsepower=283 hp", "Fuel Type (Primary)=Electric",
                "Electrification=BEV (Battery Electric Vehicle)"), shown(null, data));
    }

    @Test
    public void anyRowShowsItsSection() {
        VehicleData data = new VehicleData();
        data.axles = "2";
        data.numberOfWheels = "4";
        data.tpmsType = "Direct";
        data.laneKeepingAssistance = "Standard";
        assertEquals(Arrays.asList("Drivetrain", "Axles=2", "Dimensions", "Number of Wheels=4",
                "Safety Features", "TPMS=Direct", "Advanced Features", "Lane Keeping Assist=Standard"),
                shown(null, data));
    }

    @Test
    public void emptyDataGivesNoSection() {
        VehicleData blank = new VehicleData();
        blank.doors = "";
        blank.plantCity = "";
        assertEquals(Collections.emptyList(), shown(null, blank));
        assertEquals(Arrays.asList("Vehicle Identification", "VIN=" + VIN), shown(VIN, blank));
    }

    @Test
    public void combinedRowsReadAsBefore() {
        VehicleData data = new VehicleData();
        data.displacementL = "2.5";
        data.displacementCC = "2488";
        data.wheelSizeFront = "18";
        data.wheelSizeRear = "19";
        data.plantCity = "Testville";
        data.plantCountry = "United States (USA)";
        data.curbWeight = "3500";
        data.gvwr = "Class 2E: 6,001 - 7,000 lb (2,722 - 3,175 kg)";
        data.basePrice = "30000";
        List<String> shown = shown(null, data);
        for (String row : Arrays.asList("Displacement=2.5 (2488 cc)", "Wheel Size=18\" / 19\"",
                "Plant Location=TESTVILLE, UNITED STATES (USA)", "Curb Weight=3500 lbs", "GVWR Class=Class 2E",
                "GVWR (lbs)=6,001 - 7,000 lb", "GVWR (kg)=2,722 - 3,175 kg", "Base MSRP=$30000")) {
            assertTrue(row + " in " + shown, shown.contains(row));
        }
    }

    /** obd-6jgo: the decoder gives US units, the rows follow the Units setting. */
    @Test
    public void topSpeedFollowsTheUnitSystem() {
        VehicleData data = new VehicleData();
        data.topSpeed = "100";
        assertRow("Engine & Performance", "Top Speed=161 km/h", data, Units.UnitSystem.METRIC);
        assertRow("Engine & Performance", "Top Speed=100 mph", data, Units.UnitSystem.IMPERIAL);
        assertEquals("100", data.topSpeed);
    }

    @Test
    public void wheelbaseFollowsTheUnitSystem() {
        VehicleData data = new VehicleData();
        data.wheelBase = "110.2";
        assertRow("Body & Structure", "Wheelbase=2799 mm", data, Units.UnitSystem.METRIC);
        assertRow("Body & Structure", "Wheelbase=110.2 inches", data, Units.UnitSystem.IMPERIAL);
        assertEquals("110.2", data.wheelBase);
    }

    @Test
    public void curbWeightFollowsTheUnitSystem() {
        VehicleData data = new VehicleData();
        data.curbWeight = "3500";
        assertRow("Weight", "Curb Weight=1588 kg", data, Units.UnitSystem.METRIC);
        assertRow("Weight", "Curb Weight=3500 lbs", data, Units.UnitSystem.IMPERIAL);
        assertEquals("3500", data.curbWeight);
    }

    @Test
    public void textThatIsNotANumberIsShownAsItIs() {
        VehicleData data = new VehicleData();
        data.wheelBase = "Requires internet"; // what VINDecoder fills in offline
        for (Units.UnitSystem system : Units.UnitSystem.values()) {
            assertRow("Body & Structure", "Wheelbase=Requires internet", data, system);
        }
    }

    /** obd-15s6: a wrong check digit was only logged. */
    @Test
    public void aVinThatFailsItsCheckSaysSo() {
        VehicleData data = new VehicleData();
        assertEquals(Arrays.asList("Vehicle Identification",
                "VIN=TESTVN00300000001 (check digit does not match)"), shown("TESTVN00300000001", data));
        assertEquals(Arrays.asList("Vehicle Identification",
                "VIN=TESTVN0O200000001 (not a well-formed VIN)"), shown("TESTVN0O200000001", data));
        data.decodeNote = "1 - Check Digit";
        assertEquals(Arrays.asList("Vehicle Identification", "VIN=" + VIN,
                "Data Source", "Decoder Note=1 - Check Digit"), shown(VIN, data));
    }

    /** obd-u6jy: "Requires internet" stands alone in a row, never inside a text made of several fields. */
    @Test
    public void combinedRowsLeaveOutWhatRequiresInternet() {
        VehicleData data = new VehicleData();
        data.displacementL = "1.5";
        data.displacementCC = "Requires internet";
        data.plantCity = "Requires internet";
        data.plantCountry = "Japan";
        assertEquals(Arrays.asList("Engine & Performance", "Displacement=1.5",
                "Manufacturing", "Plant Location=JAPAN"), shown(null, data));

        VehicleData cityOnly = new VehicleData();
        cityOnly.plantCity = "Requires internet";
        assertEquals(Arrays.asList("Manufacturing", "Plant Location=Requires internet"), shown(null, cityOnly));
    }

    private static void assertRow(String title, String row, VehicleData data, Units.UnitSystem system) {
        assertEquals(Arrays.asList(title, row), shown(null, data, system));
    }

    private static List<String> shown(String vin, VehicleData data) {
        return shown(vin, data, Units.UnitSystem.IMPERIAL);
    }

    private static List<String> shown(String vin, VehicleData data, Units.UnitSystem system) {
        List<String> lines = new ArrayList<>();
        for (VehicleInfoSections.Section section : VehicleInfoSections.of(vin, data, system)) {
            lines.add(section.title);
            for (VehicleInfoSections.Row row : section.rows) {
                lines.add(row.label + "=" + row.value);
            }
        }
        return lines;
    }
}
