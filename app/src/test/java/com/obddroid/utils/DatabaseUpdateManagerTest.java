package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class DatabaseUpdateManagerTest {

    @Test
    public void downloadUrlIsPinnedToAVersionNotLatest() {
        assertFalse(DatabaseUpdateManager.DB_DOWNLOAD_URL.contains("@latest"));
        assertTrue(DatabaseUpdateManager.DB_DOWNLOAD_URL.startsWith("https://"));
        assertTrue(DatabaseUpdateManager.DB_DOWNLOAD_URL.contains(
            "@cardog/corgi@" + DatabaseUpdateManager.DB_PACKAGE_VERSION + "/"));
        assertTrue(DatabaseUpdateManager.DB_PACKAGE_VERSION.matches("\\d+\\.\\d+\\.\\d+"));
    }

    @Test
    public void pinnedHashIsALowerCaseSha256() {
        assertTrue(DatabaseUpdateManager.DB_SHA256.matches("[0-9a-f]{64}"));
    }

    @Test
    public void sha256HexMatchesKnownVector() throws Exception {
        String abc = DatabaseUpdateManager.sha256Hex(
            new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", abc);
    }

    @Test
    public void hashMatchesOnlyTheSameDigest() {
        String pinned = DatabaseUpdateManager.DB_SHA256;
        assertTrue(DatabaseUpdateManager.hashMatches(pinned, pinned));
        assertTrue(DatabaseUpdateManager.hashMatches(pinned.toUpperCase(), pinned));
        String flipped = (pinned.charAt(0) == '0' ? "1" : "0") + pinned.substring(1);
        assertFalse(DatabaseUpdateManager.hashMatches(flipped, pinned));
        assertFalse(DatabaseUpdateManager.hashMatches(pinned.substring(1), pinned));
        assertFalse(DatabaseUpdateManager.hashMatches(null, pinned));
        assertFalse(DatabaseUpdateManager.hashMatches("", pinned));
    }

    @Test
    public void releaseIdNamesThePinnedVersion() {
        assertEquals("corgi-" + DatabaseUpdateManager.DB_PACKAGE_VERSION,
            DatabaseUpdateManager.DB_RELEASE_ID);
    }
}
