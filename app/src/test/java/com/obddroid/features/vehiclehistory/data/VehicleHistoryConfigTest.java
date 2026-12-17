package com.obddroid.features.vehiclehistory.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.BuildConfig;

import org.junit.Test;

public class VehicleHistoryConfigTest {

    @Test
    public void blankOrMissingUrlTurnsTheFeatureOff() {
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl(null));
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl(""));
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl("   "));
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl("https://"));
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl("https:///"));
    }

    @Test
    public void cleartextUrlTurnsTheFeatureOff() {
        // The network security config refuses cleartext: an http proxy could only fail.
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl("http://192.168.1.20:3000"));
        assertFalse(VehicleHistoryConfig.isUsableProxyUrl("192.168.1.20:3000"));
    }

    @Test
    public void httpsUrlTurnsTheFeatureOnAndLosesTrailingSlashes() {
        assertTrue(VehicleHistoryConfig.isUsableProxyUrl("https://history.example"));
        assertTrue(VehicleHistoryConfig.isUsableProxyUrl("  HTTPS://history.example/  "));
        assertEquals("https://history.example", VehicleHistoryConfig.normalise("https://history.example//"));
        assertEquals("", VehicleHistoryConfig.normalise("http://history.example"));
    }

    @Test
    public void buildWithoutAProxyHidesTheFeature() {
        // Default builds (and every release until a provider is licensed) set no proxy.
        assertEquals(VehicleHistoryConfig.isUsableProxyUrl(BuildConfig.VEHICLE_HISTORY_PROXY_URL),
                VehicleHistoryConfig.isAvailable());
        if (BuildConfig.VEHICLE_HISTORY_PROXY_URL.isEmpty()) {
            assertFalse(VehicleHistoryConfig.isAvailable());
            assertEquals("", VehicleHistoryConfig.proxyBaseUrl());
        }
    }

    @Test
    public void noProviderKeyIsCompiledIntoTheApp() throws Exception {
        for (java.lang.reflect.Field f : BuildConfig.class.getDeclaredFields()) {
            String name = f.getName();
            assertFalse("BuildConfig must not carry a provider key: " + name,
                    name.contains("AUTOCHECK") || (name.contains("HISTORY") && name.contains("KEY")));
        }
    }
}
