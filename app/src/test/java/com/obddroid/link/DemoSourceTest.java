package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.demo.DemoAdapter;
import com.obddroid.link.demo.DemoVehicle;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The demo source (spec C17) behind the real engine: everything the app reads from a car comes
 * back from the demo through the same session, decoding and link as from an adapter. Time is
 * virtual, so values are known exactly at each moment of the drive cycle.
 */
public class DemoSourceTest {

    private final VirtualClock clock = new VirtualClock();
    private final DemoVehicle car = new DemoVehicle(clock);
    private final DemoAdapter adapter = new DemoAdapter(car, clock, (lock, ms) -> clock.advance(ms));
    private VehicleLink link;

    @After
    public void shutDown() throws Exception {
        if (link != null) {
            link.shutdown().get(5, TimeUnit.SECONDS);
        }
    }

    private ObdClient connected() {
        ObdClient client = new ObdClient(adapter, clock, LinkOptions.defaults(), TestSupport.table(), LinkLogger.NONE);
        InitResult r = client.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        return client;
    }

    /** Moves the virtual clock to {@code seconds} after the car was made (it never goes back). */
    private void at(double seconds) {
        clock.advance((long) (seconds * 1000) - clock.nowMillis());
    }

    private static double value(ObdResult<List<DecodedValue>> r, int pid, String field) {
        assertTrue("read failed: " + r.error(), r.isOk());
        for (DecodedValue v : r.value()) {
            if (v.pid() == pid && v.field().equals(field)) {
                return v.value();
            }
        }
        throw new AssertionError("no PID " + Integer.toHexString(pid) + " " + field + " in " + r.value());
    }

    private static double value(ObdResult<List<DecodedValue>> r, int pid) {
        return value(r, pid, "value");
    }

    private static List<String> codes(ObdResult<List<Dtc>> r) {
        assertTrue("read failed: " + r.error(), r.isOk());
        List<String> codes = new ArrayList<>();
        for (Dtc d : r.value()) {
            codes.add(d.code());
        }
        return codes;
    }

    private static MonitorStatus monitorStatus(ObdClient client) {
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x01);
        assertTrue(r.isOk());
        return r.value().get(0).monitorStatus();
    }

    @Test
    public void initialisationFindsCanAndReadsTheVinAndSupportedPids() {
        ObdClient client = new ObdClient(adapter, clock, LinkOptions.defaults(), TestSupport.table(), LinkLogger.NONE);
        InitResult r = client.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals("ELM327 v1.5", r.adapter().identity());
        assertEquals("OBD-Droid demo adapter", r.adapter().description());
        assertEquals(14.1, r.adapter().voltage(), 0.15);
        assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, client.protocol());
        assertTrue(r.adapter().protocolAutomatic());
        assertNotNull(r.vin());
        assertEquals(DemoVehicle.VIN, r.vin().get(0).text());
        for (int pid : new int[] {0x01, 0x0C, 0x0D, 0x05, 0x2F, 0x42, 0x5C, 0xA6}) {
            assertTrue("PID " + Integer.toHexString(pid), r.supportedPids().isSupported(pid));
        }
        assertFalse(r.supportedPids().isSupported(0x0A));
    }

    @Test
    public void liveValuesFollowTheDriveCycle() {
        ObdClient client = connected();
        at(5);
        assertEquals(0, value(client.readCurrent(0x0D), 0x0D), 0);
        assertEquals(780, value(client.readCurrent(0x0C), 0x0C), 13);

        at(50); // cruising at 90 km/h in fifth gear
        ObdResult<List<DecodedValue>> cruise = client.readCurrent(0x0C, 0x0D, 0x04, 0x11, 0x0B, 0x05);
        assertEquals(90, value(cruise, 0x0D), 0);
        assertEquals(2340, value(cruise, 0x0C), 0);
        assertEquals(40.4, value(cruise, 0x04), 0.3);
        assertEquals(Boolean.TRUE, client.multiPidAccepted());

        at(100); // braking
        assertEquals(car.speedKmh(), value(client.readCurrent(0x0D), 0x0D), 1);
    }

    @Test
    public void engineWarmsUpAndFuelLevelFalls() {
        ObdClient client = connected();
        at(3);
        double coldCoolant = value(client.readCurrent(0x05), 0x05);
        double fullTank = value(client.readCurrent(0x2F), 0x2F);
        assertEquals(24, coldCoolant, 2);
        at(1_200);
        assertEquals(90, value(client.readCurrent(0x05), 0x05), 0.5);
        assertTrue(value(client.readCurrent(0x2F), 0x2F) < fullTank - 4);
        assertEquals(1_200, value(client.readCurrent(0x1F), 0x1F), 1);
        assertTrue(value(client.readCurrent(0xA6), 0xA6) > 48_211.4 + 10);
    }

    @Test
    public void troubleCodesComeFromTheEngineAndTheTransmissionHasNone() {
        ObdClient client = connected();
        assertEquals(Arrays.asList("P0301", "P0420"), codes(client.readDtcs(Dtc.Kind.STORED)));
        assertEquals(Collections.singletonList("P0171"), codes(client.readDtcs(Dtc.Kind.PENDING)));
        assertEquals(Collections.singletonList("P0420"), codes(client.readDtcs(Dtc.Kind.PERMANENT)));
        ObdResult<List<Dtc>> identified = client.readDtcs(Dtc.Kind.STORED, true);
        assertTrue(identified.isOk());
        for (Dtc d : identified.value()) {
            assertEquals(DemoVehicle.ENGINE, d.ecu());
        }
        MonitorStatus status = monitorStatus(client);
        assertTrue(status.milOn());
        assertEquals(2, status.dtcCount());
        assertTrue(status.allSupportedComplete());
    }

    @Test
    public void freezeFrameWasStoredByTheMisfire() {
        ObdClient client = connected();
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue("snapshot failed: " + r.error(), r.isOk());
        FreezeFrame ff = r.value();
        assertTrue(ff.exists());
        assertEquals("P0301", ff.dtc().code());
        double rpm = -1;
        double speed = -1;
        for (DecodedValue v : ff.values()) {
            if (v.pid() == 0x0C) {
                rpm = v.value();
            } else if (v.pid() == 0x0D) {
                speed = v.value();
            }
        }
        assertEquals(2140, rpm, 0);
        assertEquals(31, speed, 0);
    }

    @Test
    public void vehicleInfoNamesBothEcus() {
        ObdClient client = connected();
        ObdResult<List<VehicleInfo>> cal = client.readVehicleInfo(VehicleInfo.CALIBRATION_ID, true);
        assertTrue(cal.isOk());
        assertEquals(2, cal.value().size());
        List<String> texts = new ArrayList<>();
        for (VehicleInfo info : cal.value()) {
            texts.add(Integer.toHexString(info.ecu()).toUpperCase(java.util.Locale.ROOT) + " " + info.text());
        }
        Collections.sort(texts);
        assertEquals(Arrays.asList("7E8 " + DemoVehicle.ENGINE_CALIBRATION_ID, "7E9 " + DemoVehicle.TRANSMISSION_CALIBRATION_ID),
                texts);

        ObdResult<List<VehicleInfo>> names = client.readVehicleInfo(VehicleInfo.ECU_NAME, true);
        assertTrue(names.isOk());
        String joined = names.value().toString();
        assertTrue(joined, joined.contains("EngineControl"));
        assertTrue(joined, joined.contains("TransmissionCtl"));

        ObdResult<List<VehicleInfo>> cvn = client.readVehicleInfo(VehicleInfo.CVN, true);
        assertTrue(cvn.isOk());
        assertTrue(cvn.value().toString(), cvn.value().toString().contains("5EED0B0D"));
    }

    @Test
    public void monitorTestsPassForTheOxygenSensorAndFailForTheCatalyst() {
        ObdClient client = connected();
        ObdResult<List<MonitorTest>> r = client.readAllMonitorTests(false);
        assertTrue("read failed: " + r.error(), r.isOk());
        MonitorTest threshold = null;
        MonitorTest catalyst = null;
        for (MonitorTest t : r.value()) {
            if (t.mid() == 0x01 && t.tid() == 0x01) {
                threshold = t;
            } else if (t.mid() == 0x21) {
                catalyst = t;
            }
        }
        assertNotNull(threshold);
        assertEquals(0.450, threshold.value(), 1e-9);
        assertEquals(MonitorTest.Outcome.PASSED, threshold.outcome());
        assertNotNull(catalyst);
        assertEquals(MonitorTest.Outcome.FAILED, catalyst.outcome());
    }

    @Test
    public void clearingResetsCodesFreezeFrameAndMonitorsThenTheCatalystCodeReturns() {
        ObdClient client = connected();
        at(30);
        ClearResult cleared = client.clearDtcs(ClearConfirmation.userConfirmed());
        assertEquals(ClearResult.Outcome.ACCEPTED, cleared.outcome());
        assertTrue(codes(client.readDtcs(Dtc.Kind.STORED)).isEmpty());
        assertTrue(codes(client.readDtcs(Dtc.Kind.PENDING)).isEmpty());
        assertEquals(Collections.singletonList("P0420"), codes(client.readDtcs(Dtc.Kind.PERMANENT)));
        ObdResult<FreezeFrame> ff = client.snapshotFreezeFrame(0);
        assertTrue(!ff.isOk() || !ff.value().exists());
        MonitorStatus status = monitorStatus(client);
        assertFalse(status.milOn());
        assertFalse(status.allSupportedComplete());
        assertEquals(0, value(client.readCurrent(0x31), 0x31), 1);
        ObdResult<List<MonitorTest>> tests = client.readAllMonitorTests(false);
        assertTrue(tests.isOk());
        for (MonitorTest t : tests.value()) {
            assertEquals(t.toString(), MonitorTest.Outcome.NOT_COMPLETED, t.outcome());
        }

        at(30 + 301); // the catalyst monitor has run again: still bad
        assertEquals(Collections.singletonList("P0420"), codes(client.readDtcs(Dtc.Kind.PENDING)));
        assertTrue(monitorStatus(client).monitor("catalyst").complete);
        assertFalse(monitorStatus(client).monitor("EVAP system").complete);
    }

    @Test
    public void selectingTheTransmissionGivesANegativeResponseForCurrentData() {
        ObdClient client = connected();
        assertTrue(client.selectEcu(DemoVehicle.TRANSMISSION).isOk());
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);
        assertFalse(r.isOk());
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.error());
        assertEquals(0x11, r.nrc());
        assertTrue(client.selectAllEcus().isOk());
        assertTrue(client.readCurrent(0x0C).isOk());
    }

    @Test
    public void vehicleLinkConnectsThroughTheOpenerAndPolls() throws Exception {
        ValueStore store = new ValueStore(TestSupport.table(), clock);
        link = new VehicleLink(store, null, clock, TestSupport.table(), null, (lock, ms) -> clock.advance(ms));
        InitResult r = link.connect(() -> adapter, LinkOptions.defaults(), "demo").get(5, TimeUnit.SECONDS);
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        java.util.concurrent.CountDownLatch speeds = new java.util.concurrent.CountDownLatch(5);
        store.observe(0x01, 0x0D, new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                speeds.countDown();
            }
        });
        link.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue("no polled values", speeds.await(5, TimeUnit.SECONDS));
        assertNotNull(store.latest(0x01, 0x0C, "value"));
        link.disconnect().get(5, TimeUnit.SECONDS);
    }
}
