package com.obddroid.utils;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * A phone that is online, with a fake web client in the place of the one that asks NHTSA (obd-78m3).
 * The real decoders run up to the request; nothing leaves the machine. All answers are invented.
 */
public final class FakeVinWeb {

    /** The settings the decoders read. */
    public final MemoryPreferences settings = new MemoryPreferences();
    /** The VIN of every request, in order. */
    public final List<String> requests = new CopyOnWriteArrayList<>();
    /** Runs while a request is under way. */
    public Runnable duringRequest = () -> { };
    /** The make in the phone's own database, or null when it does not have the car. */
    public String offlineMake = "Offmake";
    /** How long the phone's own database takes. */
    long offlineMillis;

    private final Semaphore onlineDone = new Semaphore(0);
    private final Context context;

    public FakeVinWeb(File database) {
        context = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public String getPackageName() {
                return "test";
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return settings;
            }

            @Override
            public File getDatabasePath(String name) {
                return database;
            }
        };
    }

    public void turn(boolean on) {
        settings.with(OnlineVinDecoding.KEY, on);
    }

    /** A decoder as the app makes it at a start, on this phone. */
    public VINDecoder newDecoder() {
        return new VINDecoder(new NhtsaVINDecoder(context) {
            @Override
            public VehicleData decode(String vin) {
                try {
                    return super.decode(vin);
                } finally {
                    onlineDone.release();
                }
            }

            @Override
            boolean isNetworkAvailable() {
                return true;
            }

            @Override
            String fetchVinData(String vin) {
                requests.add(vin);
                duringRequest.run();
                return NhtsaVINDecoderTest.answer("Error Code", "0", "Make", "ONMAKE");
            }
        }, new NhtsaOfflineVINDecoder(context) {
            @Override
            public void reloadDatabase() {
                // there is no file to read again
            }

            @Override
            public VehicleInfo decode(String vin) {
                try {
                    Thread.sleep(offlineMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                VehicleInfo info = new VehicleInfo();
                info.make = offlineMake;
                info.valid = offlineMake != null;
                info.errorMessage = info.valid ? null : "WMI not found in database";
                return info;
            }
        });
    }

    /** Waits until the online part of one more decode is over, with or without a request. */
    public void awaitDecode() throws InterruptedException {
        assertTrue("no decode was started", onlineDone.tryAcquire(10, TimeUnit.SECONDS));
    }
}
