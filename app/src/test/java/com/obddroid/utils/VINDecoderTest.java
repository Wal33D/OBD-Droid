package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/** obd-15s6: an online answer without a make must not win over the offline database. Invented answers. */
public class VINDecoderTest {

    private static final String VIN = "TESTVN00200000001"; // invented
    private static final String UNKNOWN = NhtsaVINDecoderTest.answer("Error Code", "7,11",
            "Error Text", "7 - Not registered", "Make", null);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void theOfflineResultStandsWhenNhtsaDoesNotKnowTheVin() throws Exception {
        VehicleData data = decode(UNKNOWN, "Testmake");
        assertTrue(data.isValid());
        assertEquals("Testmake", data.getMake());
        assertEquals("Offline Database", data.dataSource);
    }

    @Test(timeout = 4000) // the race alone waits 5 seconds
    public void whenNeitherKnowsTheVinNhtsasReasonIsGivenAtOnce() throws Exception {
        VehicleData data = decode(UNKNOWN, null);
        assertFalse(data.isValid());
        assertEquals("7 - Not registered", data.getErrorMessage());
    }

    @Test(timeout = 4000)
    public void withoutAnOnlineAnswerTheOfflineReasonIsGiven() throws Exception {
        VehicleData data = decode(null, null);
        assertFalse(data.isValid());
        assertEquals("WMI not found in database", data.getErrorMessage());
    }

    @Test
    public void anOnlineResultIsUsedWhenOfflineHasNone() throws Exception {
        VehicleData data = decode(NhtsaVINDecoderTest.answer("Error Code", "0", "Make", "TESTMAKE"), null);
        assertTrue(data.isValid());
        assertEquals("NHTSA API (Online)", data.dataSource);
    }

    /** @param online NHTSA's answer, or null without a network; @param offlineMake null when not in the database */
    private VehicleData decode(String online, String offlineMake) throws Exception {
        File database = folder.newFile();
        Context context = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getDatabasePath(String name) {
                return database;
            }
        };
        return new VINDecoder(new NhtsaVINDecoder(context) {
            @Override
            public VehicleData decode(String vin) {
                return online == null ? null : parseNhtsaResponse(online, vin);
            }
        }, new NhtsaOfflineVINDecoder(context) {
            @Override
            public VehicleInfo decode(String vin) {
                VehicleInfo info = new VehicleInfo();
                info.make = offlineMake;
                info.valid = offlineMake != null;
                info.errorMessage = info.valid ? null : "WMI not found in database";
                return info;
            }
        }).decode(VIN);
    }
}
