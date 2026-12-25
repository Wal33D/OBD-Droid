package com.obddroid.services;

import static org.junit.Assert.assertEquals;

import com.obddroid.connection.LinkService;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What a row of the CSV log holds once a value went away (obd-ytan). The service's own observer
 * runs on the app's value store; no file is written.
 */
public class CsvLoggingServiceTest {

    private static final int BOOST = 0xF180;
    private static final int GPS = 0xF101;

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
        service.segment.saveRow();
        service.segment = new CsvLoggingService.CsvData(service.segment);

        store.markUnavailable(0x01, 0x0D);
        put(0x0C, 1800);

        assertEquals("1800,", lastRow());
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
