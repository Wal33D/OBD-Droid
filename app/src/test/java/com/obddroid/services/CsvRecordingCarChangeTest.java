package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A recording goes on in the same file only for the same car, as far as the app can tell; all its
 * files are named at the end (obd-9nms). The VINs are invented.
 */
public class CsvRecordingCarChangeTest {

    private static final String CAR_A = "TESTVINCARA000001";
    private static final String CAR_B = "TESTVINCARB000002";
    private static final int SPEED = 0x0D;
    private static final int COOLANT = 0x05;
    private static final int GPS = 0xF101;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final ValueStore store = LinkService.get().values();
    private final VehicleManager vehicles = VehicleManager.getInstance();
    private FakeLink link;
    private TestRecorder recorder;

    @Before
    public void record() {
        store.clear(ValueStore.ANY);
        vehicles.clearVehicle();
        link = FakeLink.install(FakePhone.PHONE);
        recorder = new TestRecorder(folder.getRoot());
        recorder.start();
    }

    @After
    public void tearDown() {
        recorder.close();
        link.remove();
        vehicles.clearVehicle();
        store.unregister(ValueKey.of(0x01, GPS, "value"));
        store.clear(ValueStore.ANY);
    }

    @Test
    public void readingsOfOneConnectionStayInOneFile() throws IOException {
        connect("one", null);
        read(SPEED, 61);
        recorder.pass(10_000);
        vehicles.setVIN(CAR_A); // read later than the first values
        read(SPEED, 62);
        recorder.pass(50_000);
        read(SPEED, 63);

        assertFiles("0D_VALUE 61 62 63");
    }

    @Test
    public void anotherVinStartsAFileWithItsOwnColumnsAndBothAreNamed() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        read(COOLANT, 83);
        loseConnection();
        connect("one", CAR_B);
        read(SPEED, 17);

        List<File> files = assertFiles("0D_VALUE,05_VALUE 61, 61,83", "0D_VALUE 17");
        String names = "[" + files.get(0).getName() + ", " + files.get(1).getName() + "]";
        int stopped = CsvLoggingService.STATUS_STOPPED;
        assertEquals(Arrays.asList("notification " + stopped + " " + names, "message " + stopped + " " + names),
                recorder.told);
    }

    @Test
    public void theSameVinGoesOnInTheFileHoweverItComesBack() throws IOException {
        keepSensorOn();
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        pauseWithSensorRows();
        connect("two", CAR_A);
        read(SPEED, 62);

        assertEquals(1, filesAtTheEnd().size());
    }

    @Test
    public void aShortDropoutWithoutAVinStaysInTheFile() throws IOException {
        connect("one", null);
        read(SPEED, 61);
        loseConnection();
        recorder.pass(30_000);
        connect("one", null);
        read(SPEED, 62);

        assertFiles("0D_VALUE 61 62");
    }

    @Test
    public void anotherAdapterWithoutAVinStartsAFile() throws IOException {
        connect("one", null);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17);

        assertFiles("0D_VALUE 61", "0D_VALUE 17");
    }

    /** The sensor's rows keep the recording going, but not the car. */
    @Test
    public void aLongBreakWithoutAVinStartsAFileThoughASensorWasRecorded() throws IOException {
        keepSensorOn();
        connect("one", null);
        read(SPEED, 61);
        loseConnection();
        pauseWithSensorRows();
        connect("one", null);
        read(SPEED, 17);

        List<File> files = filesAtTheEnd();
        assertEquals(2, files.size());
        assertEquals("the sensor goes on in the new file", Collections.singletonList("GPS,0D_VALUE 9,17"),
                contents(files.subList(1, 2)));
    }

    @Test
    public void theDemoAndACarAreNeverInOneFile() throws IOException {
        connect("one", null);
        read(SPEED, 61);
        loseConnection();
        link.demo = true;
        read(SPEED, 40);
        store.clearVehicleValues();
        read(SPEED, 41); // the demo again
        store.clearVehicleValues();
        link.demo = false;
        connect("one", null);
        read(SPEED, 62);

        assertFiles("0D_VALUE 61", "0D_VALUE 40 41", "0D_VALUE 62");
    }

    @Test
    public void aVinThatComesLaterAndIsAnotherStartsTheFileThere() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        recorder.pass(10_000);
        connect("one", null);
        read(SPEED, 17);
        vehicles.setVIN(CAR_B);
        read(SPEED, 18);

        assertFiles("0D_VALUE 61 17", "0D_VALUE 18");
    }

    /** After a long break only the VIN can tell, so the readings before it wait for it. */
    @Test
    public void afterALongBreakTheVinDecidesForTheReadingsBeforeItToo() throws IOException {
        for (String vin : new String[]{CAR_A, CAR_B}) {
            tearDown();
            for (File file : folder.getRoot().listFiles()) {
                file.delete();
            }
            record();
            connect("one", CAR_A);
            read(SPEED, 61);
            loseConnection();
            connect("two", null);
            read(SPEED, 17);
            recorder.pass(1_000);
            vehicles.setVIN(vin);
            read(SPEED, 18);

            if (vin.equals(CAR_A)) {
                assertFiles("0D_VALUE 61 17 18");
            } else {
                assertFiles("0D_VALUE 61", "0D_VALUE 17 18");
            }
        }
    }

    /** The timer writes every ten seconds, but not what may be another car's (obd-v60a). */
    @Test
    public void aSegmentThatFallsDueDuringTheWaitDoesNotPutTheSecondCarInTheFirstOnesFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        recorder.pass(10_000);
        assertEquals("the ten seconds count from here", 1, recorder.writer.files().size());
        loseConnection();
        recorder.pass(9_000);
        connect("two", null);
        read(SPEED, 17);
        recorder.pass(2_000);
        vehicles.setVIN(CAR_B);
        read(SPEED, 18);

        assertFiles("0D_VALUE 61", "0D_VALUE 17 18");
    }

    /** The wait counts from the first reading that waits, not from the newest (obd-v60a). */
    @Test
    public void aCarThatKeepsSendingAndGivesNoVinIsRecorded() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        StringBuilder second = new StringBuilder("0D_VALUE");
        for (int speed = 1; speed <= 90; speed++) {
            read(SPEED, speed);
            passSeconds(1);
            second.append(' ').append(speed);
            assertTrue("ended after reading " + speed, CsvLoggingState.isRecording());
        }
        assertEquals("written while it runs, not only at the end", 2, recorder.writer.files().size());

        assertFiles("0D_VALUE 61", second.toString());
    }

    @Test
    public void withoutTheVinTheWaitEndsAndTheReadingsGetTheirFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17);
        recorder.pass(RecordedCar.VIN_WAIT_MS);
        read(SPEED, 18);
        loseConnection();
        connect("three", null);
        read(SPEED, 5);

        assertFiles("0D_VALUE 61", "0D_VALUE 17 18", "0D_VALUE 5");
    }

    /** The file is then the unknown car's, so the first car does not go on in it. */
    @Test
    public void theFirstCarBackAfterAnUnknownOneDoesNotGetIntoItsFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17);
        recorder.pass(RecordedCar.VIN_WAIT_MS);
        loseConnection();
        connect("one", CAR_A);
        read(SPEED, 62);

        assertFiles("0D_VALUE 61", "0D_VALUE 17", "0D_VALUE 62");
    }

    /** The minute counts from the unknown car's last reading, not from that of the car before it. */
    @Test
    public void aShortDropoutOfAnUnknownCarStaysInItsFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        recorder.pass(RecordedCar.SAME_ADAPTER_MS - RecordedCar.VIN_WAIT_MS);
        connect("two", null);
        read(SPEED, 17);
        recorder.pass(RecordedCar.VIN_WAIT_MS);
        loseConnection();
        connect("two", null);
        read(SPEED, 18);

        assertFiles("0D_VALUE 61", "0D_VALUE 17 18");
    }

    @Test
    public void readingsThatStillWaitWhenTheConnectionEndsGetTheirFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17);
        loseConnection();
        connect("three", null);
        read(SPEED, 5);

        assertFiles("0D_VALUE 61", "0D_VALUE 17", "0D_VALUE 5");
    }

    @Test
    public void readingsThatStillWaitAtTheStopGetTheirFile() throws IOException {
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17);

        assertFiles("0D_VALUE 61", "0D_VALUE 17");
    }

    /** The sensor's rows must not wait for a car that says nothing more (obd-1sjv). */
    @Test
    public void theWaitForTheVinEndsAlsoWhenTheCarGoesSilent() throws IOException {
        keepSensorOn();
        connect("one", CAR_A);
        read(SPEED, 61);
        loseConnection();
        connect("two", null);
        read(SPEED, 17); // the only one: the ignition goes off

        recorder.pass(RecordedCar.VIN_WAIT_MS - 1);
        assertEquals("the VIN may still come", 1, recorder.writer.files().size());
        recorder.pass(1);
        List<File> files = recorder.writer.files();
        assertEquals("saved right after the wait", 2, files.size());
        assertEquals(Collections.singletonList("0D_VALUE 17"), contents(files.subList(1, 2)));

        pauseWithSensorRows();
        assertTrue("the sensor keeps the recording going", CsvLoggingState.isRecording());
    }

    /** The pause falls due while nothing may be written yet, but the car is sending (obd-7oh6). */
    @Test
    public void theRecordingDoesNotPauseWhileReadingsWaitForTheVinAfterABreak() throws IOException {
        connect("one", CAR_A);
        recorder.pass(7_000);
        read(SPEED, 61); // written 3 s later, from when the minute without rows counts
        loseConnection();
        passSeconds(62);
        assertTrue("the pause is not due yet", CsvLoggingState.isRecording());
        connect("one", null);
        for (int speed = 1; speed <= 5; speed++) {
            read(SPEED, speed);
            passSeconds(1);
            assertTrue("paused after reading " + speed, CsvLoggingState.isRecording());
        }
        vehicles.setVIN(CAR_A);
        read(SPEED, 6);
        passSeconds(1);

        assertTrue("the rows that waited are written before the pause is due", CsvLoggingState.isRecording());
        assertFiles("0D_VALUE 61 1 2 3 4 5 6");
    }

    /** The minute ends with the car's next reading, not with a sensor's on the new connection. */
    @Test
    public void aSensorsReadingDoesNotMakeTheBreakShorter() {
        keepSensorOn();
        store.publish(0x01, GPS, "value", 2, null);
        connect("one", null);
        read(SPEED, 61);
        loseConnection();
        recorder.pass(50_000);
        connect("one", null);
        store.publish(0x01, GPS, "value", 3, null);
        recorder.pass(20_000);
        read(SPEED, 17);

        assertEquals(2, filesAtTheEnd().size());
    }

    private void connect(String adapter, String vin) {
        link.adapter = adapter;
        for (ConnectionState state : new ConnectionState[]{ConnectionState.CONNECTING, ConnectionState.CONNECTED}) {
            link.connection(state);
            vehicles.onAdapterState(state); // in the app it listens to the link
        }
        if (vin != null) {
            vehicles.setVIN(vin);
        }
    }

    private void loseConnection() {
        store.clearVehicleValues();
        link.connection(ConnectionState.OFFLINE);
        vehicles.onAdapterState(ConnectionState.OFFLINE);
    }

    /** A value of the car, in a row of its own. */
    private void read(int pid, double value) {
        recorder.time.advance(100);
        store.put(DecodedValue.replayed(0x01, pid, "value", "PID " + pid, "", 0, value, null, 0x7E8));
        sleepAMillisecond();
    }

    /** As in the app, where the timer runs every second. */
    private void passSeconds(int seconds) {
        for (int i = 0; i < seconds; i++) {
            recorder.pass(1_000);
        }
    }

    private void keepSensorOn() {
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, GPS, "value")
                .label("GPS").mnemonic("GPS").unitMetric("").decimals(0).build());
    }

    private void pauseWithSensorRows() {
        for (int i = 0; i < 7; i++) {
            store.publish(0x01, GPS, "value", 3 + i, null);
            sleepAMillisecond();
            recorder.pass(10_000);
        }
    }

    /** Rows are kept under the wall time in milliseconds: two in the same one would be one. */
    private static void sleepAMillisecond() {
        try {
            Thread.sleep(2);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    /** Ends the recording and returns its files, oldest first. */
    private List<File> filesAtTheEnd() {
        CsvLoggingService.CsvWriterThread writer = recorder.writer;
        recorder.stop();
        return writer.files();
    }

    /** @param expected per file its columns and the rows, without their time */
    private List<File> assertFiles(String... expected) throws IOException {
        List<File> files = filesAtTheEnd();
        assertEquals(Arrays.asList(expected), contents(files));
        return files;
    }

    private static List<String> contents(List<File> files) throws IOException {
        List<String> contents = new ArrayList<>();
        for (File file : files) {
            StringBuilder content = new StringBuilder();
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                content.append(content.length() == 0 ? "" : " ").append(line.substring(line.indexOf(',') + 1));
            }
            contents.add(content.toString());
        }
        return contents;
    }
}
