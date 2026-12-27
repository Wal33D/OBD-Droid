package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.utils.NhtsaOfflineVINDecoder.VehicleInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The model of the offline VIN decoder (obd-ud3r). All data is invented. */
public class OfflineVinModelTest {

    private static final String VIN = VinTables.withCheckDigit("1ZZAB1C20RF000001");

    private VinTables tables;
    private int code;
    private int comet;
    private int meteor;

    @Before
    public void setUp() throws Exception {
        tables = new VinTables();
        code = tables.code("1ZZ", "INVENTED CARS", 2, null);
        comet = tables.name("Model", "Comet");
        meteor = tables.name("Model", "Meteor");
    }

    @After
    public void tearDown() throws Exception {
        tables.close();
    }

    @Test
    public void theModelIsFoundInTheSecondSchemaOfTheCode() throws Exception {
        tables.pattern(tables.schema(code, "Meteor Schema for 1ZZ", 2020, null), "XY", 28, meteor);
        tables.pattern(tables.schema(code, "Comet Schema for 1ZZ", 2020, 2025), "AB", 28, comet);

        assertEquals("Comet", tables.decode(VIN).model);
    }

    @Test
    public void theNameOfASchemaIsNeverTheModel() throws Exception {
        tables.pattern(tables.schema(code, "Meteor Schema for 1ZZ", 2020, null), "XY", 28, meteor);
        tables.schema(code, "Invented Manufacturing Plant", 2020, null);

        VehicleInfo car = tables.decode(VIN);

        assertTrue(car.valid);
        assertEquals("2024", car.modelYear);
        assertNull(car.model);
    }

    @Test
    public void aSchemaOfOtherYearsIsNotRead() throws Exception {
        tables.pattern(tables.schema(code, "Meteor Schema", 2010, 2023), "AB1C2", 28, meteor);
        tables.pattern(tables.schema(code, "Comet Schema", 2024, null), "AB", 28, comet);

        assertEquals("Comet", tables.decode(VIN).model);
    }

    @Test
    public void theBestKeyOfAllSchemasDecides() throws Exception {
        tables.pattern(tables.schema(code, "Meteor Schema", 2020, null), "A", 28, meteor);
        tables.pattern(tables.schema(code, "Comet Schema", 2020, null), "AB1", 28, comet);

        assertEquals("Comet", tables.decode(VIN).model);
    }

    @Test
    public void twoModelsThatFitEquallyWellGiveNone() throws Exception {
        tables.pattern(tables.schema(code, "Meteor Schema", 2020, null), "AB", 28, meteor);
        tables.pattern(tables.schema(code, "Comet Schema", 2020, null), "*B1", 28, comet);

        assertNull(tables.decode(VIN).model);
    }

    @Test
    public void theEngineIsNotReadFromTheSchemaOfAnotherModel() throws Exception {
        int schemaOfMeteor = tables.schema(code, "Meteor Schema", 2020, null);
        tables.pattern(schemaOfMeteor, "XY", 28, meteor);
        tables.pattern(schemaOfMeteor, "***C2", 13, "5.0");
        tables.pattern(schemaOfMeteor, "****2", 14, "2");
        int schemaOfComet = tables.schema(code, "Comet Schema", 2020, null);
        tables.pattern(schemaOfComet, "AB", 28, comet);
        tables.pattern(schemaOfComet, "***C", 13, "2.0");
        int schemaOfAll = tables.schema(code, "Invented restraint schema", 2020, null);
        tables.pattern(schemaOfAll, "**1", 34, "GX");

        VehicleInfo car = tables.decode(VIN);

        assertEquals("2.0", car.displacementL);
        assertNull(car.doors);
        assertEquals("GX", car.series);
    }
}
