package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.obddroid.utils.NhtsaOfflineVINDecoder.VehicleInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Which vPIC patterns the offline VIN decoder reads for a car (obd-3tjl). All data is invented. */
public class OfflineVinPatternsTest {

    private static final String VIN = VinTables.withCheckDigit("1ZZAB1C20RF000001");

    private VinTables tables;
    private int schema;

    @Before
    public void setUp() throws Exception {
        tables = new VinTables();
        int code = tables.code("1ZZ", "INVENTED CARS", 2, null);
        schema = tables.schema(code, "Invented schema", 2020, null);
    }

    @After
    public void tearDown() throws Exception {
        tables.close();
    }

    @Test
    public void wheelbaseAndDisplacementComeFromTheirOwnElements() throws Exception {
        tables.pattern(schema, "AB", 109, "Sport package");
        tables.pattern(schema, "AB", 111, "106.3");
        tables.pattern(schema, "AB", 11, "1998");
        tables.pattern(schema, "AB", 12, "122");
        tables.pattern(schema, "AB", 13, "2.0");
        tables.pattern(schema, "AB", 9, "4");

        VehicleInfo car = tables.decode(VIN);

        assertEquals("106.3", car.wheelBase);
        assertEquals("1998", car.displacementCC);
        assertEquals("2.0", car.displacementL);
        assertEquals("4", car.engineCylinders);
    }

    @Test
    public void trim2AndCubicInchesAloneShowNothing() throws Exception {
        tables.pattern(schema, "AB", 109, "Sport package");
        tables.pattern(schema, "AB", 12, "122");

        VehicleInfo car = tables.decode(VIN);

        assertNull(car.wheelBase);
        assertNull(car.displacementCC);
    }

    @Test
    public void aKeyForAnotherPlantOrAnotherOffsetIsNotUsed() throws Exception {
        tables.pattern(schema, "*****|*G", 13, "1.1");
        tables.pattern(schema, "B1", 13, "2.2");
        tables.pattern(schema, "**1C", 13, "3.3");

        assertEquals("3.3", tables.decode(VIN).displacementL);
    }

    @Test
    public void theKeyThatSettlesMorePositionsWins() throws Exception {
        tables.pattern(schema, "A****", 13, "1.1");
        tables.pattern(schema, "AB1[A-D]", 13, "2.2");
        tables.pattern(schema, "AB", 13, "3.3");

        assertEquals("2.2", tables.decode(VIN).displacementL);
    }

    @Test
    public void equallyGoodKeysThatDisagreeGiveNoValue() throws Exception {
        tables.pattern(schema, "AB", 13, "1.1");
        tables.pattern(schema, "A*1", 13, "2.2");
        tables.pattern(schema, "AB", 14, "4");
        tables.pattern(schema, "A*1", 14, "4");

        VehicleInfo car = tables.decode(VIN);

        assertNull(car.displacementL);
        assertEquals("4", car.doors);
    }

    @Test
    public void anAttributeIsReadOnlyWithTheTableOfItsElement() throws Exception {
        int gasoline = tables.name("FuelType", "Gasoline");
        tables.pattern(schema, "AB", 24, gasoline);
        // the number of another element that is also an id of DriveType
        tables.sql("INSERT INTO DriveType VALUES (4, 'Invented drive')");
        tables.pattern(schema, "AB", 14, "4");

        VehicleInfo car = tables.decode(VIN);

        assertEquals("Gasoline", car.fuelTypePrimary);
        assertNull(car.driveType);
    }

    @Test
    public void cylindersComeFromTheEngineModelWhenNoPatternHasThem() throws Exception {
        tables.pattern(schema, "AB", 18, "ZX9");
        int engine = tables.name("EngineModel", "ZX9");
        tables.sql("INSERT INTO EngineModelPattern VALUES (1, " + engine + ", 9, '6')");
        tables.sql("INSERT INTO EngineModelPattern VALUES (2, " + engine + ", 13, '3.0')");
        assertEquals("6", tables.decode(VIN).engineCylinders);

        tables.pattern(schema, "AB", 9, "4");
        assertEquals("4", tables.decode(VIN).engineCylinders);
    }

    @Test
    public void cylindersAreLeftOutWhenTheEngineModelIsNotKnown() throws Exception {
        tables.pattern(schema, "AB", 18, "ZX8");
        VehicleInfo car = tables.decode(VIN);
        assertEquals("ZX8", car.engineModel);
        assertNull(car.engineCylinders);
    }
}
