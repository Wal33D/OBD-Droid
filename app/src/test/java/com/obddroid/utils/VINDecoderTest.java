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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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

    /** obd-foih: the first start copies 68 MB; a VIN that comes meanwhile is decoded when that is done. */
    @Test(timeout = 30_000)
    public void aVinThatComesWhileTheDatabaseIsCopiedIsDecodedAfterwards() throws Exception {
        CountDownLatch copied = new CountDownLatch(1);
        VINDecoder decoder = whileCopying(copied);
        ScheduledExecutorService copy = Executors.newSingleThreadScheduledExecutor();
        copy.schedule(copied::countDown, 6, TimeUnit.SECONDS); // longer than the race of the two decoders
        try {
            VehicleData data = decoder.decode(VIN);
            assertTrue(data.getErrorMessage(), data.isValid());
            assertEquals("Testmake", data.getMake());
        } finally {
            copy.shutdownNow();
        }
    }

    @Test(timeout = 15_000)
    public void theWaitForTheDatabaseHasAnEnd() throws Exception {
        CountDownLatch copied = new CountDownLatch(1);
        VINDecoder decoder = whileCopying(copied);
        decoder.databaseTimeoutMs = 200;
        try {
            VehicleData data = decoder.decode(VIN);
            assertFalse(data.isValid());
            assertEquals("VIN decode failed: the VIN database is not ready yet", data.getErrorMessage());
        } finally {
            copied.countDown();
        }
    }

    /** The real offline decoder, on a phone where the copy cannot be written. */
    @Test(timeout = 4000)
    public void aCopyThatFailsEndsWithAPlainErrorAtOnce() throws Exception {
        Context context = contextWith(new File(folder.newFile(), "vpic.lite.db")); // its folder is a file
        VehicleData data = new VINDecoder(offline(context), new NhtsaOfflineVINDecoder(context)).decode(VIN);
        assertFalse(data.isValid());
        assertEquals("the VIN database on this phone cannot be read", data.getErrorMessage());
    }

    /** A decoder without a network whose database is open once {@code copied} is counted down. */
    private VINDecoder whileCopying(CountDownLatch copied) throws Exception {
        Context context = contextWith(folder.newFile());
        return new VINDecoder(offline(context), new NhtsaOfflineVINDecoder(context) {
            @Override
            void open() {
                try {
                    copied.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public VehicleInfo decode(String vin) {
                open();
                VehicleInfo info = new VehicleInfo();
                info.make = "Testmake";
                info.valid = true;
                return info;
            }
        });
    }

    private static NhtsaVINDecoder offline(Context context) {
        return new NhtsaVINDecoder(context) {
            @Override
            public VehicleData decode(String vin) {
                return null;
            }
        };
    }

    /** @param online NHTSA's answer, or null without a network; @param offlineMake null when not in the database */
    private VehicleData decode(String online, String offlineMake) throws Exception {
        Context context = contextWith(folder.newFile());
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

    private static Context contextWith(File database) {
        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getDatabasePath(String name) {
                return database;
            }
        };
    }
}
