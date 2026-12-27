package com.obddroid.telemetry;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.hardware.FakeSensorManager;
import android.location.FakeLocationManager;

import com.obddroid.connection.MemoryPreferences;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;

/**
 * What the GPS and motion managers need of a phone, in memory, for JVM tests. There is only
 * {@link #PHONE}: the managers live as long as the process and keep the first phone they get.
 */
public final class FakePhone extends ContextWrapper {
    public static final FakePhone PHONE = new FakePhone();

    public final FakeLocationManager location = new FakeLocationManager();
    public final FakeSensorManager sensors = new FakeSensorManager();
    private final SharedPreferences preferences = new MemoryPreferences();
    private File noBackup;
    public int locationPermission = PackageManager.PERMISSION_GRANTED;

    private FakePhone() {
        super(null);
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public Object getSystemService(String name) {
        if (Context.LOCATION_SERVICE.equals(name)) {
            return location;
        }
        return Context.SENSOR_SERVICE.equals(name) ? sensors : null;
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return preferences;
    }

    /** A folder on the disk, made for this run of the tests. */
    @Override
    public synchronized File getNoBackupFilesDir() {
        if (noBackup == null) {
            try {
                noBackup = Files.createTempDirectory("fake-phone").toFile();
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            noBackup.deleteOnExit();
        }
        return noBackup;
    }

    @Override
    public int checkPermission(String permission, int pid, int uid) {
        return locationPermission;
    }

    /** There are no asset files here; the managers then use the names from the resources. */
    @Override
    public AssetManager getAssets() {
        throw FakePhone.<RuntimeException>unchecked(new FileNotFoundException("no assets in a unit test"));
    }

    @SuppressWarnings("unchecked")
    private static <E extends Exception> E unchecked(Exception e) throws E {
        throw (E) e;
    }
}
