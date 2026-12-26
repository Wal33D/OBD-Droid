package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** obd-qtcu: the makes the VIN decoder gives, by the names of the fault code database. */
public class DTCDatabaseCodeListTest {

    /** The database is built from one file per maker, plus one per code letter and one for the rest. */
    private static final File SOURCES = new File("../modules/dtc-database/data/source-data");
    private static final String SUFFIX = "_codes.txt";

    @Test
    public void theMakersAreThoseOfTheDatabase() {
        String[] files = SOURCES.list((dir, name) -> name.endsWith(SUFFIX));
        assertNotNull(SOURCES.getAbsolutePath(), files);
        Set<String> makers = new HashSet<>();
        for (String file : files) {
            makers.add(file.substring(0, file.length() - SUFFIX.length()).toUpperCase(Locale.ROOT));
        }
        makers.removeAll(Arrays.asList("P", "B", "C", "U", "OTHER"));

        assertEquals(makers, DTCDatabaseCodeList.MAKERS);
    }

    @Test
    public void everyMakerIsFoundByItsOwnName() {
        for (String maker : DTCDatabaseCodeList.MAKERS) {
            assertEquals(maker, DTCDatabaseCodeList.makerOf(maker));
            assertEquals(maker, DTCDatabaseCodeList.makerOf(" " + maker.toLowerCase(Locale.ROOT)));
        }
    }

    @Test
    public void makesTheDatabaseNamesDifferently() {
        assertEquals("CHEVY", DTCDatabaseCodeList.makerOf("CHEVROLET"));
        assertEquals("CHEVY", DTCDatabaseCodeList.makerOf("Chevrolet"));
        assertEquals("MERCEDES", DTCDatabaseCodeList.makerOf("MERCEDES-BENZ"));
        assertEquals("MERCEDES", DTCDatabaseCodeList.makerOf("Mercedes Benz"));
    }

    @Test
    public void aMakeWithoutAListHasNoName() {
        for (String make : new String[] {null, "", "Volvo", "Other", "Generic"}) {
            assertNull(make, DTCDatabaseCodeList.makerOf(make));
        }
    }
}
