package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.utils.VehicleData;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** obd-wlwr: a VIN decoder section is there when any of its rows is. */
public class VehicleInfoSectionsTest {

    private static final String VIN = "TESTVN00000000001"; // invented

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

    private static List<String> shown(String vin, VehicleData data) {
        List<String> lines = new ArrayList<>();
        for (VehicleInfoSections.Section section : VehicleInfoSections.of(vin, data)) {
            lines.add(section.title);
            for (VehicleInfoSections.Row row : section.rows) {
                lines.add(row.label + "=" + row.value);
            }
        }
        return lines;
    }
}
