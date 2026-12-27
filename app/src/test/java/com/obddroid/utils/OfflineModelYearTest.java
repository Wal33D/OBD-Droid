package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The model year of the offline VIN decoder (obd-rh16). All VINs are invented. */
public class OfflineModelYearTest {

    private static final String CODES = "ABCDEFGHJKLMNPRSTVWXY123456789";

    private VinTables tables;

    @Before
    public void setUp() throws Exception {
        tables = new VinTables();
        tables.code("1ZZ", "INVENTED CARS", 2, null);
        tables.code("2ZZ", "INVENTED PICKUPS", 3, null);
        tables.code("3ZZ", "INVENTED HEAVY TRUCKS", 3, 2);
        tables.code("4ZZ", "INVENTED MOTORCYCLES", 1, null);
    }

    @After
    public void tearDown() throws Exception {
        tables.close();
    }

    @Test
    public void aDigitInPosition7IsTheCycleOf1980() {
        for (int i = 0; i < 30; i++) {
            assertEquals("code " + CODES.charAt(i), Integer.valueOf(1980 + i),
                NhtsaOfflineVINDecoder.decodeYear(CODES.charAt(i), '4', 2039));
        }
    }

    @Test
    public void aLetterInPosition7IsTheCycleOf2010() {
        for (int i = 0; i < 30; i++) {
            assertEquals("code " + CODES.charAt(i), Integer.valueOf(2010 + i),
                NhtsaOfflineVINDecoder.decodeYear(CODES.charAt(i), 'C', 2039));
        }
    }

    @Test
    public void noYearIsMoreThanOneAheadOfToday() {
        for (int i = 0; i < 30; i++) {
            int expected = 2010 + i <= 2027 ? 2010 + i : 1980 + i;
            assertEquals("code " + CODES.charAt(i), Integer.valueOf(expected),
                NhtsaOfflineVINDecoder.decodeYear(CODES.charAt(i), 'C', 2026));
        }
    }

    @Test
    public void unusedCharactersGiveNoYear() {
        for (char c : "IOQUZ0".toCharArray()) {
            assertNull("code " + c, NhtsaOfflineVINDecoder.decodeYear(c, '4', 2026));
            assertNull("code " + c, NhtsaOfflineVINDecoder.decodeYear(c, 'C', 2026));
        }
    }

    @Test
    public void carsAndLightTrucksFollowPosition7() {
        assertEquals("2024", yearOf("1ZZAB1C20RA000001"));
        assertEquals("1994", yearOf("1ZZAB1420RA000001"));
        assertEquals("1997", yearOf("1ZZAB1420VA000001"));
        assertEquals("1997", yearOf("2ZZAB1420VA000001"));
        assertEquals("2000", yearOf("1ZZAB1C20YA000001"));
    }

    @Test
    public void otherVehiclesWithADigitThereAreNotTakenForCarsOfThe1980s() {
        assertEquals("2012", yearOf("3ZZAB1420CA000001"));
        assertEquals("2012", yearOf("4ZZAB1420CA000001"));
        assertEquals("2003", yearOf("3ZZAB14203A000001"));
    }

    @Test
    public void aVinWithoutTheNorthAmericanCheckDigitIsNotJudgedByPosition7() {
        assertEquals("2010", tables.decode("1ZZZZZ1KZAW000001").modelYear);
        assertEquals("2005", tables.decode("1ZZZZZ1KZ5W000001").modelYear);
        // 1996 or 2026
        assertNull(tables.decode("1ZZZZZ1KZTW000001").modelYear);
    }

    private String yearOf(String vin) {
        return tables.decode(VinTables.withCheckDigit(vin)).modelYear;
    }
}
