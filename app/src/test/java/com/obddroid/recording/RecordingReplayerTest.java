package com.obddroid.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** docs/ui-spec.md 3.9: UI-EXP-05, and recording a session from the store. */
public class RecordingReplayerTest {

    private final VirtualClock clock = new VirtualClock(10_000);
    private final ValueStore store = new ValueStore(null, clock);

    /** Records what the store tells observers, as "+storeTime key=value". */
    private List<String> watch() {
        List<String> seen = new ArrayList<>();
        store.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                seen.add("+" + (atMillis - 10_000) + " " + key + "="
                        + (value.hasNumber() ? String.valueOf(value.value()) : value.text()));
            }
        });
        return seen;
    }

    @Test
    public void uiExp05_replayPutsSamplesIntoTheStoreInTimeOrder() {
        List<String> seen = watch();
        RecordingReplayer replayer = new RecordingReplayer(RecordingTestData.sample(), store);
        assertEquals(0, replayer.nextOffsetMillis());

        assertEquals(2, replayer.advanceTo(0));
        clock.advance(250);
        assertEquals(1, replayer.advanceTo(400));
        assertEquals(500, replayer.nextOffsetMillis());
        clock.advance(250);
        assertEquals(2, replayer.advanceTo(500));
        assertTrue(replayer.isFinished());
        assertEquals(-1, replayer.nextOffsetMillis());
        assertEquals(0, replayer.advanceTo(10_000));

        assertEquals(List.of(
                "+0 01/0C/value=812.4",
                "+0 01/05/value@7E8=85.25",
                "+250 01/0C/value=1500.0",
                "+500 01/03/system1=Closed loop",
                "+500 01/0C/value=null"), seen);
        // The last value of each key is what the store now holds.
        DecodedValue rpm = store.get(ValueKey.of(0x01, 0x0C, "value"));
        assertFalse("n/a sample replays as not available", rpm.isAvailable());
        assertEquals("Closed loop", store.get(RecordingTestData.FUEL_SYSTEM).text());
    }

    @Test
    public void uiExp05_replayKeepsTheReportingEcu() {
        new RecordingReplayer(RecordingTestData.sample(), store).replayAll();
        DecodedValue coolant = store.get(RecordingTestData.COOLANT);
        assertNotNull("coolant is filed under its ECU", coolant);
        assertEquals(0x7E8, coolant.ecu());
        assertEquals(85.25, coolant.value(), 0);
        assertEquals("Coolant temperature", coolant.name());
        assertEquals(null, store.get(ValueKey.of(0x01, 0x05, "value")));
        assertEquals(EcuMessage.UNKNOWN_ECU, store.get(RecordingTestData.RPM).ecu());
    }

    @Test
    public void recordThenReplayKeepsTheEcu() {
        SessionRecorder recorder = new SessionRecorder(store, 0);
        recorder.start();
        store.put(DecodedValue.replayed(0x01, 0x05, "value", "Coolant temperature", "°C", 0, 90, null, 0x7E9));
        Recording r = recorder.stop();
        assertEquals(new ValueKey(0x01, 0x05, "value", 0x7E9), r.channels().get(0).key());

        ValueStore other = new ValueStore(null, new VirtualClock());
        new RecordingReplayer(r, other).replayAll();
        assertEquals(90, other.get(new ValueKey(0x01, 0x05, "value", 0x7E9)).value(), 0);
    }

    @Test
    public void uiExp05_replayAllAndRewind() {
        List<String> seen = watch();
        RecordingReplayer replayer = new RecordingReplayer(RecordingTestData.sample(), store);
        assertEquals(5, replayer.replayAll());
        replayer.rewind();
        assertFalse(replayer.isFinished());
        assertEquals(5, replayer.replayAll());
        assertEquals(10, seen.size());
        assertEquals(seen.subList(0, 5), seen.subList(5, 10));
    }

    @Test
    public void uiExp05_replayRegistersUnknownSensorChannels() {
        ValueKey gps = RecordingTestData.GPS_SPEED;
        assertEquals(null, store.definition(gps.service(), gps.pid(), gps.field()));
        new RecordingReplayer(RecordingTestData.withSensor(), store).replayAll();
        ValueDefinition d = store.definition(gps.service(), gps.pid(), gps.field());
        assertNotNull(d);
        assertEquals("GPS speed", d.label());
        assertEquals("mph", d.unitImperial());
        assertEquals(42.5, store.get(gps).value(), 0);
    }

    @Test
    public void uiExp05_replayOfALoadedFile() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RecordingFile.write(RecordingTestData.sample(), out);
        Recording loaded = RecordingFile.read(new ByteArrayInputStream(out.toByteArray()));
        List<String> seen = watch();
        new RecordingReplayer(loaded, store).replayAll();
        assertEquals(5, seen.size());
        assertEquals("+0 01/0C/value=812.4", seen.get(0));
    }

    @Test
    public void recorderCapturesValuesWithStoreTimeFromTheFirstValue() {
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF101, "gps_speed")
                .label("GPS speed").unitMetric("km/h").decimals(1).build());
        SessionRecorder recorder = new SessionRecorder(store, 1_765_958_400_000L);
        store.put(DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 700, null));
        recorder.start();
        assertTrue(recorder.isRecording());
        clock.advance(40);
        store.put(DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 800, null));
        clock.advance(100);
        store.publish(0x01, 0xF101, "gps_speed", 12.5, null);
        store.put(DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 820, null));
        Recording r = recorder.stop();
        assertFalse(recorder.isRecording());
        store.put(DecodedValue.computed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, 900, null));

        assertEquals(1_765_958_400_000L, r.startedAtEpochMillis());
        assertEquals(2, r.channels().size());
        assertEquals("Engine speed", r.channels().get(0).label());
        assertEquals("rpm", r.channels().get(0).unitMetric());
        assertEquals("GPS speed", r.channels().get(1).label());
        assertEquals(ValueDefinition.Source.SENSOR, r.channels().get(1).source());
        assertEquals(List.of(
                new Recording.Sample(0, 0, 800, null),
                new Recording.Sample(100, 1, 12.5, null),
                new Recording.Sample(100, 0, 820, null)), r.samples());
        assertEquals(3, recorder.sampleCount());
    }

    @Test
    public void recorderLeavesOutStructuredValues() throws Exception {
        PidDecoder decoder = new PidDecoder(table());
        List<DecodedValue> bitmap = decoder.decodePid(0x01, 0x00, -1, new int[] {0xBE, 0x1F, 0xA8, 0x13},
                EcuMessage.UNKNOWN_ECU);
        List<DecodedValue> rpm = decoder.decodePid(0x01, 0x0C, -1, new int[] {0x0C, 0x80}, EcuMessage.UNKNOWN_ECU);
        assertNotNull("bitmap has structured content", bitmap.get(0).detail());
        SessionRecorder recorder = new SessionRecorder(store, 0);
        recorder.start();
        store.putAll(bitmap);
        store.putAll(rpm);
        Recording r = recorder.stop();
        assertEquals(1, r.channels().size());
        assertEquals(ValueKey.of(rpm.get(0)), r.channels().get(0).key());
        assertEquals(1, r.samples().size());
        assertEquals(800, r.samples().get(0).value(), 0);
    }

    /** The shipped PID table, from the class path or the source tree. */
    private static PidTable table() throws Exception {
        try {
            return PidTable.standard();
        } catch (IllegalStateException e) {
            File dir = new File("src/resources/com/obddroid/link");
            try (Reader pids = new InputStreamReader(new FileInputStream(new File(dir, "j1979-pids.tsv")),
                    StandardCharsets.UTF_8);
                    Reader enums = new InputStreamReader(new FileInputStream(new File(dir, "j1979-enums.tsv")),
                            StandardCharsets.UTF_8)) {
                return PidTable.parse(pids, enums);
            }
        }
    }

    @Test
    public void recorderStoppedBeforeStartGivesAnEmptyRecording() {
        Recording r = new SessionRecorder(store, 3).stop();
        assertEquals(0, r.samples().size());
        assertEquals(3, r.startedAtEpochMillis());
    }

    @Test
    public void recordThenReplayGivesTheSameValues() {
        SessionRecorder recorder = new SessionRecorder(store, 0);
        recorder.start();
        store.put(DecodedValue.computed(0x01, 0x0D, "value", "Vehicle speed", "km/h", 0, 30, null));
        clock.advance(500);
        store.put(DecodedValue.computed(0x01, 0x0D, "value", "Vehicle speed", "km/h", 0, 35, null));
        Recording r = recorder.stop();

        ValueStore other = new ValueStore(null, new VirtualClock());
        List<Double> replayed = new ArrayList<>();
        other.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                replayed.add(value.value());
            }
        });
        new RecordingReplayer(r, other).replayAll();
        assertEquals(List.of(30.0, 35.0), replayed);
    }
}
