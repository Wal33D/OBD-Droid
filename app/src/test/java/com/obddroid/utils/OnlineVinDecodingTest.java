package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.MemoryPreferences;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Collections;

/** obd-78m3: with "Decode VIN online" off no request carries a VIN to NHTSA. Invented VINs and answers. */
public class OnlineVinDecodingTest {

    private static final String VIN = "TESTVN00200000001"; // invented

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private FakeVinWeb web;

    @Before
    public void setUp() throws Exception {
        web = new FakeVinWeb(folder.newFile());
    }

    @Test
    public void aNewInstallDecodesOnline() {
        assertTrue(OnlineVinDecoding.isOn(new MemoryPreferences()));
        VehicleData data = web.newDecoder().decode(VIN);
        assertEquals(Collections.singletonList(VIN), web.requests);
        assertEquals("NHTSA API (Online)", data.dataSource);
    }

    @Test
    public void anUpdateFromAVersionWithoutTheSwitchDecodesOnline() {
        web.settings.with("auto_reconnect_on_startup", false).with("measure_system", "1");
        web.newDecoder().decode(VIN);
        assertEquals(Collections.singletonList(VIN), web.requests);
    }

    @Test
    public void offThePhoneDecodesAloneWithoutARequest() {
        web.turn(false);
        VehicleData data = web.newDecoder().decode(VIN);
        assertTrue(data.isValid());
        assertEquals("Offmake", data.getMake());
        assertEquals("Offline Database", data.dataSource);
        assertEquals(Collections.emptyList(), web.requests);
    }

    @Test
    public void offAndNotInTheDatabaseTheReasonIsTheSwitchNotTheVin() {
        web.turn(false);
        web.offlineMake = null;
        VehicleData data = web.newDecoder().decode(VIN);
        assertFalse(data.isValid());
        assertEquals(OnlineVinDecoding.OFF_MESSAGE, data.getErrorMessage());
        assertEquals(Collections.emptyList(), web.requests);
    }

    @Test
    public void offAndTheDatabaseTooSlowTheReasonIsTheSwitchToo() {
        web.turn(false);
        web.offlineMillis = 7000; // longer than the decoder's 5 seconds and databaseTimeoutMs together
        VINDecoder decoder = web.newDecoder();
        decoder.databaseTimeoutMs = 200;
        assertEquals(OnlineVinDecoding.OFF_MESSAGE, decoder.decode(VIN).getErrorMessage());
    }

    @Test
    public void turnedOffDuringARequestItsAnswerCountsAndNoNewOneStarts() {
        web.offlineMake = null;
        web.duringRequest = () -> web.turn(false);
        VINDecoder decoder = web.newDecoder();
        assertEquals("ONMAKE", decoder.decode(VIN).getMake());
        assertFalse(decoder.decode(VIN).isValid());
        assertEquals(Collections.singletonList(VIN), web.requests);
    }

    @Test
    public void turnedOnAgainTheNextDecodeAsksNhtsa() {
        web.turn(false);
        VINDecoder decoder = web.newDecoder();
        decoder.decode(VIN);
        web.turn(true);
        decoder.decode(VIN);
        assertEquals(Collections.singletonList(VIN), web.requests);
    }
}
