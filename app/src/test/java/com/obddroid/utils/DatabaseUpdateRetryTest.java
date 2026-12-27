package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A failed update of the VIN database is not tried again at every check (obd-t6q6). No network. */
public class DatabaseUpdateRetryTest {

    private static final long HOUR_MS = 60L * 60 * 1000;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final MemoryPreferences settings = new MemoryPreferences();
    private int downloads;

    @Test
    public void aCheckSoonAfterAFailureDoesNotDownload() throws Exception {
        assertEquals("failed", check());
        assertEquals(1, downloads);

        assertEquals("not needed", check());
        assertEquals(1, downloads);
    }

    @Test
    public void theNextDayItIsTriedAgain() throws Exception {
        settings.with("last_failure_timestamp", System.currentTimeMillis() - 25 * HOUR_MS);
        assertEquals("failed", check());
        assertEquals(1, downloads);
    }

    @Test
    public void aFailureInTheFutureDoesNotBlockForever() throws Exception {
        settings.with("last_failure_timestamp", System.currentTimeMillis() + 1000 * HOUR_MS);
        assertEquals("failed", check());
    }

    private String check() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        String[] result = new String[1];
        DatabaseUpdateManager manager = new DatabaseUpdateManager(context()) {
            @Override
            boolean isWiFiConnected() {
                return true;
            }

            @Override
            String downloadFile(String url, File target, UpdateCallback callback) throws IOException {
                downloads++;
                throw new IOException("invented failure");
            }
        };
        manager.checkForUpdates(new DatabaseUpdateManager.UpdateCallback() {
            @Override
            public void onUpdateStarted() {
            }

            @Override
            public void onUpdateProgress(int bytesDownloaded, int totalBytes) {
            }

            @Override
            public void onUpdateSuccess(String newVersion) {
                end("success");
            }

            @Override
            public void onUpdateFailed(String error) {
                end("failed");
            }

            @Override
            public void onUpdateNotNeeded() {
                end("not needed");
            }

            private void end(String how) {
                result[0] = how;
                done.countDown();
            }
        });
        assertTrue("no answer", done.await(10, TimeUnit.SECONDS));
        manager.shutdown();
        return result[0];
    }

    private Context context() {
        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return settings;
            }

            @Override
            public File getCacheDir() {
                return folder.getRoot();
            }
        };
    }
}
