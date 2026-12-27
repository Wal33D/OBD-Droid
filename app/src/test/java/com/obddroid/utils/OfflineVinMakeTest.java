package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.utils.NhtsaOfflineVINDecoder.VehicleInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The make of the offline VIN decoder (obd-rlnz). All data is invented. */
public class OfflineVinMakeTest {

    private static final String VIN = VinTables.withCheckDigit("1ZZAB1C20RF000001");

    private VinTables tables;

    @Before
    public void setUp() throws Exception {
        tables = new VinTables();
    }

    @After
    public void tearDown() throws Exception {
        tables.close();
    }

    @Test
    public void theMakeOfTheCodeIsTakenNotTheNameOfTheManufacturer() throws Exception {
        int code = tables.code("1ZZ", "TOYOTA MOTOR INVENTED", 2, null);
        tables.sql("INSERT INTO Wmi_Make VALUES (" + code + ", " + tables.name("Make", "Lexus") + ")");

        assertEquals("Lexus", tables.decode(VIN).make);
    }

    @Test
    public void theModelDecidesBetweenTheMakesOfOneCode() throws Exception {
        int code = sharedCode();
        int schema = tables.schema(code, "Invented schema", 2020, null);
        int comet = tables.name("Model", "Comet");
        tables.pattern(schema, "AB", 28, comet);
        tables.sql("INSERT INTO Make_Model SELECT 1, Id, " + comet + " FROM Make WHERE Name = 'Ram'");
        // the same name as a model of another make
        int other = tables.name("Model", "Comet");
        tables.sql("INSERT INTO Make_Model SELECT 2, Id, " + other + " FROM Make WHERE Name = 'Jeep'");

        VehicleInfo car = tables.decode(VIN);

        assertEquals("Comet", car.model);
        assertEquals("Ram", car.make);
    }

    @Test
    public void severalMakesWithoutAModelLeaveTheMakeOpen() throws Exception {
        sharedCode();

        VehicleInfo car = tables.decode(VIN);

        assertTrue(car.valid);
        assertNull(car.make);
        assertEquals("FCA INVENTED LLC", car.manufacturer);
    }

    @Test
    public void aCodeWithoutAnyMakeGetsItFromTheManufacturer() throws Exception {
        tables.code("1ZZ", "INVENTED HONDA MOTOR CO.", 2, null);

        assertEquals("Honda", tables.decode(VIN).make);
    }

    @Test
    public void theVehicleTypeIsThatOfTheCode() throws Exception {
        tables.sql("INSERT INTO VehicleType VALUES (2, 'Passenger Car')");
        tables.code("1ZZ", "INVENTED CARS", 2, null);

        assertEquals("Passenger Car", tables.decode(VIN).vehicleType);
    }

    private int sharedCode() throws Exception {
        int code = tables.code("1ZZ", "FCA INVENTED LLC", 2, null);
        for (String make : new String[] {"Jeep", "Ram"}) {
            tables.sql("INSERT INTO Wmi_Make VALUES (" + code + ", " + tables.name("Make", make) + ")");
        }
        return code;
    }
}
