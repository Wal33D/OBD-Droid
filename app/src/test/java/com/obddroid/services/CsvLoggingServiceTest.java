package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LinkService;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What a row of the CSV log holds once a value went away (obd-ytan), and which file a value that
 * arrives late goes to (obd-obo5), and how often a row is saved (obd-lrtl). The service's own observer runs on the app's value store.
 */
public class CsvLoggingServiceTest {

    private static final int BOOST = 0xF180;
    private static final int GPS = 0xF101;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final ValueStore store = LinkService.get().values();
    private final CsvLoggingService service = new CsvLoggingService();
    private ValueStore.Subscription subscription;

    @Before
    public void setUp() {
        store.clear(ValueStore.ANY);
        CsvLoggingState.resetCounters();
        CsvLoggingState.setRecording(true);
        subscription = store.observe(CsvLoggingService.SERVICE_LIVE_DATA, ValueStore.ANY, service.valueObserver);
    }

    @After
    public void tearDown() {
        subscription.cancel();
        CsvLoggingState.setRecording(false);
        CsvLoggingState.resetCounters();
        store.unregister(ValueKey.of(0x01, BOOST, "value"));
        store.unregister(ValueKey.of(0x01, GPS, "value"));
        store.clear(ValueStore.ANY);
    }

    @Test
    public void aValueThatStoppedAnsweringLeavesItsCellEmpty() throws IOException {
        put(0x0C, 1726);
        put(0x0D, 60);
        assertEquals("1726,60", lastRow());

        store.markUnavailable(0x01, 0x0D);
        put(0x0C, 1800);
        assertEquals("1800,", lastRow());

        put(0x0D, 61);
        assertEquals("1800,61", lastRow());
    }

    @Test
    public void theNextVehiclesRowsHoldNothingOfTheLastOnes() throws IOException {
        put(0x0C, 1726);
        put(0x0D, 60);
        List<String> before = columns();

        store.clearVehicleValues();
        put(0x05, 83);

        assertEquals(",,83", lastRow());
        assertEquals("the columns written so far keep their place",
                before, columns().subList(0, before.size()));
        assertEquals(3, columns().size());
    }

    @Test
    public void aPhoneSensorsReadingOutlivesTheVehicles() throws IOException {
        register(ValueDefinition.Source.SENSOR, GPS, "GPS_SPEED");
        store.publish(0x01, GPS, "value", 12, null);
        put(0x0C, 1726);

        store.clearVehicleValues();
        put(0x05, 83);

        assertEquals("12,,83", lastRow());
    }

    @Test
    public void aDeletedCustomValueLeavesItsCellEmpty() throws IOException {
        register(ValueDefinition.Source.CUSTOM, BOOST, "BOOST");
        store.publish(0x01, BOOST, "value", 50, null);
        put(0x0C, 1726);
        assertEquals("50,1726", lastRow());

        store.unregister(ValueKey.of(0x01, BOOST, "value"));
        put(0x0C, 1800);

        assertEquals(",1800", lastRow());
    }

    @Test
    public void aReadingNoRowHasYetIsSavedBeforeItsValueGoes() throws IOException {
        put(0x0C, 1726);
        put(0x0D, 60); // within the shortest row interval of the one before: not in a row yet

        store.markUnavailable(0x01, 0x0D);

        assertEquals("1726,60", rows().get(rows().size() - 1));
    }

    @Test
    public void theNextSegmentOfTheFileForgetsTheValueToo() throws IOException {
        put(0x0C, 1726);
        put(0x0D, 60);
        nextSegment();

        store.markUnavailable(0x01, 0x0D);
        put(0x0C, 1800);

        assertEquals("1800,", lastRow());
    }

    @Test
    public void aValueThatFirstArrivesInALaterSegmentIsANewColumn() {
        put(0x0C, 1726);
        nextSegment();

        put(0x0C, 1800);
        assertFalse(service.segment.hasNewColumns());

        put(0x05, 83);
        assertTrue(service.segment.hasNewColumns());

        put(0x0C, 1810);
        assertTrue("until the segment is written", service.segment.hasNewColumns());

        nextSegment();
        put(0x05, 84);
        assertFalse(service.segment.hasNewColumns());
    }

    @Test
    public void aNewColumnStartsANewFileWithItsOwnHeader() throws IOException {
        CsvLoggingService.CsvWriterThread writer = new CsvLoggingService.CsvWriterThread(folder.getRoot(), failed -> { });
        put(0x0C, 1726);
        put(0x0D, 60);
        writer.writeOut(nextSegment());
        put(0x0C, 1800);
        writer.writeOut(nextSegment());
        assertEquals("the same columns stay in one file", 1, writer.files().size());

        store.clearVehicleValues();
        put(0x05, 83);
        writer.writeOut(nextSegment());
        put(0x05, 84);
        writer.writeOut(nextSegment());
        writer.closeNow();

        // Both files start within a second or so: the second must not have replaced the first.
        List<File> files = writer.files();
        assertEquals(2, files.size());
        assertNotEquals(files.get(0), files.get(1));
        assertEquals("timestamp,0C_VALUE,0D_VALUE", linesOf(files.get(0)).get(0));
        assertEquals("timestamp,0C_VALUE,0D_VALUE,05_VALUE", linesOf(files.get(1)).get(0));
        for (File file : files) {
            // obd-z8di: the name has local time, so no 'Z', which says UTC
            assertTrue(file.getName(),
                file.getName().matches("obddroid_\\d{4}-\\d{2}-\\d{2}T\\d{6}(_\\d+)?\\.csv"));
            List<String> lines = linesOf(file);
            assertTrue(lines.size() > 2);
            for (String line : lines) {
                assertEquals(line, cells(lines.get(0)), cells(line));
            }
        }
    }

    @Test
    public void afterTheStoreWasClearedTheColumnsStartANewFile() throws IOException {
        CsvLoggingService.CsvWriterThread writer = new CsvLoggingService.CsvWriterThread(folder.getRoot(), failed -> { });
        put(0x0C, 1726);
        put(0x0D, 60);
        writer.writeOut(nextSegment());

        store.clear(ValueStore.ANY);
        put(0x0D, 61);
        writer.writeOut(nextSegment());
        writer.closeNow();

        assertEquals(2, writer.files().size());
        assertEquals("timestamp,0D_VALUE", linesOf(writer.files().get(1)).get(0));
    }

    @Test
    public void samplesATenthOfASecondApartEachGetARow() {
        VirtualClock clock = new VirtualClock(5_000);
        service.clock = clock;
        service.startIntervals();

        putEvery(clock, 100, 10);

        assertEquals(10, CsvLoggingState.getDataPoints());
        assertEquals(10, CsvLoggingState.getDataRows());
    }

    @Test
    public void fasterSamplesShareARow() {
        VirtualClock clock = new VirtualClock(5_000);
        service.clock = clock;
        service.startIntervals();

        putEvery(clock, 20, 50);

        assertEquals(50, CsvLoggingState.getDataPoints());
        assertEquals(10, CsvLoggingState.getDataRows());
    }

    @Test
    public void rowsKeepComingAfterAValueWentAway() {
        VirtualClock clock = new VirtualClock(5_000);
        service.clock = clock;
        service.startIntervals();
        put(0x0D, 60);
        store.markUnavailable(0x01, 0x0D); // saves the pending reading and restarts the interval
        assertEquals(1, CsvLoggingState.getDataRows());

        putEvery(clock, 100, 10);

        assertEquals(11, CsvLoggingState.getDataRows());
    }

    private void putEvery(VirtualClock clock, long millis, int samples) {
        for (int i = 0; i < samples; i++) {
            clock.advance(millis);
            put(0x0C, 1700 + i);
        }
    }

    /** Ends the segment as the service does when it hands it to the writer, and returns it. */
    private CsvLoggingService.CsvData nextSegment() {
        CsvLoggingService.CsvData ended = service.segment;
        ended.saveRow();
        service.segment = new CsvLoggingService.CsvData(ended);
        return ended;
    }

    private static List<String> linesOf(File file) throws IOException {
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }

    private static int cells(String line) {
        return line.split(",", -1).length;
    }

    private void put(int pid, double value) {
        store.put(DecodedValue.replayed(0x01, pid, "value", "PID " + pid, "", 0, value, null, 0x7E8));
    }

    private void register(ValueDefinition.Source source, int pid, String mnemonic) {
        ValueDefinition.Builder builder = ValueDefinition.builder(source, 0x01, pid, "value")
                .label(mnemonic).mnemonic(mnemonic).unitMetric("").decimals(0);
        store.register(builder.build());
    }

    /** The newest row without its time, as the file would get it once pending readings are saved. */
    private String lastRow() throws IOException {
        service.segment.saveRow();
        List<String> rows = rows();
        return rows.get(rows.size() - 1);
    }

    private List<String> rows() throws IOException {
        List<String> rows = new ArrayList<>();
        for (String line : output(false)) {
            rows.add(line.substring(line.indexOf(',') + 1));
        }
        return rows;
    }

    private List<String> columns() throws IOException {
        List<String> header = Arrays.asList(output(true).get(0).split(","));
        return header.subList(1, header.size());
    }

    private List<String> output(boolean header) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OutputStreamWriter writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
            service.segment.writeOutput(writer, header);
        }
        return Arrays.asList(bytes.toString("UTF-8").split("\r\n"));
    }
}
