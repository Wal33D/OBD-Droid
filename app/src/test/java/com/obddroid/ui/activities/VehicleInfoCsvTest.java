package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.decode.Units;
import com.obddroid.utils.VehicleData;

import org.junit.Test;

/** obd-oe9f: the saved CSV gives the wheelbase as the screen does. */
public class VehicleInfoCsvTest {

    private static final String VIN = "TESTVN00200000001"; // invented, with a check digit that matches
    private static final String START = "Field,Value\nVIN,\"" + VIN + "\"\n";

    @Test
    public void wheelbaseThatIsNotANumberHasNoUnit() {
        VehicleData data = new VehicleData();
        data.wheelBase = "Requires internet"; // what VINDecoder fills in offline
        for (Units.UnitSystem system : Units.UnitSystem.values()) {
            assertEquals(START + "Wheelbase,\"Requires internet\"\n", VehicleInfoCsv.of(VIN, data, system));
        }
    }

    @Test
    public void wheelbaseFollowsTheUnitSystem() {
        VehicleData data = new VehicleData();
        data.wheelBase = "110.2";
        assertEquals(START + "Wheelbase,\"2799 mm\"\n", VehicleInfoCsv.of(VIN, data, Units.UnitSystem.METRIC));
        assertEquals(START + "Wheelbase,\"110.2 inches\"\n",
                VehicleInfoCsv.of(VIN, data, Units.UnitSystem.IMPERIAL));
    }

    /** obd-15s6 */
    @Test
    public void aVinThatFailsItsCheckAndNhtsasNoteHaveTheirLines() {
        VehicleData data = new VehicleData();
        data.decodeNote = "1 - Check Digit";
        assertEquals("Field,Value\nVIN,\"TESTVN00300000001\"\nVIN Check,\"check digit does not match\"\n"
                + "Decoder Note,\"1 - Check Digit\"\n",
                VehicleInfoCsv.of("TESTVN00300000001", data, Units.UnitSystem.METRIC));
    }

    @Test
    public void everyFieldHasItsLine() {
        VehicleData data = new VehicleData();
        data.manufacturer = "TESTMAKE";
        data.model = "Model \"T\", long";
        data.modelYear = "2020";
        data.series = "S1";
        data.trim = "Base";
        data.bodyClass = "Sedan";
        data.vehicleType = "PASSENGER CAR";
        data.doors = "4";
        data.wheelBase = "110.2";
        data.engineModel = "E1";
        data.engineConfiguration = "In-Line";
        data.displacementL = "2.5";
        data.engineCylinders = "4";
        data.engineBrakeHp = "283";
        data.fuelTypePrimary = "Gasoline";
        data.transmissionStyle = "Automatic";
        data.driveType = "AWD";
        data.plantCountry = "TESTLAND";
        data.plantCity = "Testville";
        data.plantState = "";
        data.dataSource = "Invented";
        assertEquals(START
                + "Manufacturer,\"TESTMAKE\"\n"
                + "Model,\"Model \"\"T\"\", long\"\n"
                + "Year,\"2020\"\n"
                + "Series,\"S1\"\n"
                + "Trim,\"Base\"\n"
                + "Body Class,\"Sedan\"\n"
                + "Vehicle Type,\"PASSENGER CAR\"\n"
                + "Doors,\"4\"\n"
                + "Wheelbase,\"110.2 inches\"\n"
                + "Engine Model,\"E1\"\n"
                + "Configuration,\"In-Line\"\n"
                + "Displacement,\"2.5L\"\n"
                + "Cylinders,\"4\"\n"
                + "Horsepower,\"283 hp\"\n"
                + "Fuel Type,\"Gasoline\"\n"
                + "Transmission,\"Automatic\"\n"
                + "Drive Type,\"AWD\"\n"
                + "Plant Country,\"TESTLAND\"\n"
                + "Plant City,\"Testville\"\n"
                + "Data Source,\"Invented\"\n", VehicleInfoCsv.of(VIN, data, Units.UnitSystem.IMPERIAL));
    }
}
