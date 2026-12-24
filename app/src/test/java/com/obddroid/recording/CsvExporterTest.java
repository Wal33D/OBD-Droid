package com.obddroid.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.recording.CsvFormat.FieldSeparator;
import com.obddroid.recording.CsvFormat.LineSeparator;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.Executor;

/** docs/ui-spec.md 3.9: UI-EXP-01 to UI-EXP-03. */
public class CsvExporterTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static String csv(Recording r, CsvFormat f, Units.UnitSystem units) throws Exception {
        StringWriter w = new StringWriter();
        CsvExporter.write(r, f, units, w, null, null);
        return w.toString();
    }

    private static String csv(Recording r, CsvFormat f) throws Exception {
        return csv(r, f, Units.UnitSystem.METRIC);
    }

    @Test
    public void uiExp01_defaultFormat() throws Exception {
        assertEquals(
                "time [s],Engine speed [rpm],Coolant temperature [°C],Fuel system\n"
                        + "0.000,812,85.3,\n"
                        + "0.250,1500,,\n"
                        + "0.500,,,Closed loop\n",
                csv(RecordingTestData.sample(), CsvFormat.DEFAULT));
    }

    @Test
    public void uiExp01_everyFieldAndLineSeparator() throws Exception {
        Recording r = RecordingTestData.sample();
        for (FieldSeparator fs : FieldSeparator.values()) {
            for (LineSeparator ls : LineSeparator.values()) {
                String out = csv(r, new CsvFormat(fs, ls, false, false));
                String s = String.valueOf(fs.character);
                String expected = "time [s]" + s + "Engine speed [rpm]" + s + "Coolant temperature [°C]" + s
                        + "Fuel system" + ls.text
                        + "0.000" + s + "812" + s + "85.3" + s + ls.text
                        + "0.250" + s + "1500" + s + s + ls.text
                        + "0.500" + s + s + s + "Closed loop" + ls.text;
                assertEquals(fs + "/" + ls, expected, out);
            }
        }
    }

    @Test
    public void uiExp01_quotingOnQuotesEveryTextFieldButNotNumbers() throws Exception {
        String out = csv(RecordingTestData.sample(), new CsvFormat(FieldSeparator.SEMICOLON, LineSeparator.CRLF, true, false));
        assertEquals(
                "\"time [s]\";\"Engine speed [rpm]\";\"Coolant temperature [°C]\";\"Fuel system\"\r\n"
                        + "0.000;812;85.3;\r\n"
                        + "0.250;1500;;\r\n"
                        + "0.500;;;\"Closed loop\"\r\n",
                out);
    }

    @Test
    public void uiExp01_textHoldingTheSeparatorIsQuotedEvenWithQuotingOff() throws Exception {
        Recording.Builder b = new Recording.Builder(0);
        int c = b.channel(new Recording.Channel(RecordingTestData.FUEL_SYSTEM, "Fuel; system, \"1\"", "", null, 0,
                ValueDefinition.Source.STANDARD));
        b.sample(0, c, Double.NaN, "Open loop, cold");
        b.sample(1000, c, Double.NaN, "Open;loop");
        b.sample(2000, c, Double.NaN, "two\nlines");
        Recording r = b.build();

        assertEquals("time [s],\"Fuel; system, \"\"1\"\"\"\n"
                        + "0.000,\"Open loop, cold\"\n"
                        + "1.000,Open;loop\n"
                        + "2.000,\"two\nlines\"\n",
                csv(r, new CsvFormat(FieldSeparator.COMMA, LineSeparator.LF, false, false)));
        assertEquals("time [s];\"Fuel; system, \"\"1\"\"\"\n"
                        + "0.000;Open loop, cold\n"
                        + "1.000;\"Open;loop\"\n"
                        + "2.000;\"two\nlines\"\n",
                csv(r, new CsvFormat(FieldSeparator.SEMICOLON, LineSeparator.LF, false, false)));
        assertEquals("a\tb", new CsvFormat(FieldSeparator.COMMA, LineSeparator.LF, false, false).textField("a\tb"));
        assertEquals("\"a\tb\"", new CsvFormat(FieldSeparator.TAB, LineSeparator.LF, false, false).textField("a\tb"));
    }

    @Test
    public void uiExp01_preferenceValuesMapToTheChoices() {
        assertEquals(FieldSeparator.TAB, FieldSeparator.fromPreference("tab"));
        assertEquals(FieldSeparator.SEMICOLON, FieldSeparator.fromPreference("semicolon"));
        assertEquals(FieldSeparator.COMMA, FieldSeparator.fromPreference(null));
        assertEquals(LineSeparator.CR, LineSeparator.fromPreference("cr"));
        assertEquals(LineSeparator.CRLF, LineSeparator.fromPreference("crlf"));
        assertEquals(LineSeparator.LF, LineSeparator.fromPreference("bogus"));
        assertFalse(CsvFormat.DEFAULT.quoteText());
        assertFalse(CsvFormat.DEFAULT.shareAfterExport());
    }

    @Test
    public void uiExp02_numbersUseADotInADecimalCommaLocale() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            for (Locale l : new Locale[] {Locale.GERMANY, Locale.forLanguageTag("fr-FR"), Locale.forLanguageTag("ar-EG")}) {
                Locale.setDefault(l);
                String out = csv(RecordingTestData.sample(), new CsvFormat(FieldSeparator.SEMICOLON, LineSeparator.LF,
                        false, false));
                assertTrue(l + ": " + out, out.contains("\n0.000;812;85.3;\n0.250;1500;;\n"));
            }
        } finally {
            Locale.setDefault(saved);
        }
    }

    @Test
    public void imperialUnitsConvertValuesAndHeaders() throws Exception {
        Recording.Builder b = new Recording.Builder(0);
        int temp = b.channel(new Recording.Channel(RecordingTestData.COOLANT, "Coolant temperature", "°C", null, 1,
                ValueDefinition.Source.STANDARD));
        int rpm = b.channel(new Recording.Channel(RecordingTestData.RPM, "Engine speed", "rpm", null, 0,
                ValueDefinition.Source.STANDARD));
        b.sample(0, temp, 100, null);
        b.sample(0, rpm, 900, null);
        assertEquals("time [s],Coolant temperature [°F],Engine speed [rpm]\n0.000,212.0,900\n",
                csv(b.build(), CsvFormat.DEFAULT, Units.UnitSystem.IMPERIAL));
    }

    @Test
    public void exportToFileWritesUtf8AndReportsProgress() throws Exception {
        File target = new File(tmp.getRoot(), "values.csv");
        java.util.List<int[]> progress = new java.util.ArrayList<>();
        CsvExporter.export(RecordingTestData.sample(), CsvFormat.DEFAULT, Units.UnitSystem.METRIC, target,
                (done, total) -> progress.add(new int[] {done, total}), () -> false);
        String text = new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8);
        assertEquals(csv(RecordingTestData.sample(), CsvFormat.DEFAULT), text);
        assertFalse(new File(tmp.getRoot(), "values.csv.part").exists());
        int[] last = progress.get(progress.size() - 1);
        assertEquals(3, last[0]);
        assertEquals(3, last[1]);
    }

    private static Recording longRecording(int moments) {
        Recording.Builder b = new Recording.Builder(0);
        int c = b.channel(new Recording.Channel(RecordingTestData.RPM, "Engine speed", "rpm", null, 0,
                ValueDefinition.Source.STANDARD));
        for (int i = 0; i < moments; i++) {
            b.sample(i * 100L, c, 800 + i, null);
        }
        return b.build();
    }

    @Test
    public void uiExp03_cancellingStopsAndRemovesThePartialFile() throws Exception {
        Recording r = longRecording(CsvExporter.PROGRESS_EVERY * 5);
        File target = new File(tmp.getRoot(), "values.csv");
        File part = new File(tmp.getRoot(), "values.csv.part");
        boolean[] cancel = {false};
        int[] reports = {0};
        boolean[] partSeen = {false};
        try {
            CsvExporter.export(r, CsvFormat.DEFAULT, Units.UnitSystem.METRIC, target, (done, total) -> {
                reports[0]++;
                partSeen[0] |= part.exists();
                cancel[0] = true; // the user taps cancel after the first progress report
            }, () -> cancel[0]);
            fail("export ran to the end");
        } catch (CsvExporter.CancelledException expected) {
            // stopped
        }
        assertEquals("stopped after the first report", 1, reports[0]);
        assertTrue("a partial file existed while writing", partSeen[0]);
        assertFalse(target.exists());
        assertFalse(part.exists());
    }

    @Test
    public void uiExp03_cancellingAJobCallsOnCancelledAndLeavesNoFile() throws Exception {
        Recording r = longRecording(CsvExporter.PROGRESS_EVERY * 5);
        File target = new File(tmp.getRoot(), "job.csv");
        Executor direct = Runnable::run;
        CsvExportJob job = new CsvExportJob(r, CsvFormat.DEFAULT, Units.UnitSystem.METRIC, target);
        java.util.List<String> events = new java.util.ArrayList<>();
        job.start(direct, direct, new CsvExportJob.Callback() {
            @Override
            public void onProgress(int done, int total) {
                events.add("progress " + done + "/" + total);
                job.cancel();
            }

            @Override
            public void onFinished(File file, boolean share) {
                events.add("finished");
            }

            @Override
            public void onCancelled() {
                events.add("cancelled");
            }

            @Override
            public void onFailed(Exception error) {
                events.add("failed " + error);
            }
        });
        assertEquals(java.util.List.of("progress 200/1000", "cancelled"), events);
        assertFalse(target.exists());
        assertFalse(new File(tmp.getRoot(), "job.csv.part").exists());
    }

    @Test
    public void jobFinishesOnTheMainExecutorWithTheShareSetting() throws Exception {
        File target = new File(tmp.getRoot(), "done.csv");
        java.util.List<Runnable> mainQueue = new java.util.ArrayList<>();
        CsvExportJob job = new CsvExportJob(RecordingTestData.sample(),
                new CsvFormat(FieldSeparator.TAB, LineSeparator.LF, false, true), Units.UnitSystem.METRIC, target);
        File[] finished = {null};
        boolean[] share = {false};
        job.start(Runnable::run, mainQueue::add, new CsvExportJob.Callback() {
            @Override
            public void onProgress(int done, int total) {
            }

            @Override
            public void onFinished(File file, boolean shareAfterExport) {
                finished[0] = file;
                share[0] = shareAfterExport;
            }

            @Override
            public void onCancelled() {
                fail("cancelled");
            }

            @Override
            public void onFailed(Exception error) {
                fail(error.toString());
            }
        });
        assertNull("nothing delivered before the main thread runs", finished[0]);
        for (Runnable task : mainQueue) {
            task.run();
        }
        assertNotNull(finished[0]);
        assertTrue(share[0]);
        assertTrue(target.isFile());
    }

    /** A recording file that asks for two thousand million decimals exports; it ran out of memory. */
    @Test
    public void uiExp04_recordingFileWithAHugeDecimalsValueExports() throws Exception {
        String json = "{\"format\":\"obddroid-recording\",\"version\":1,\"startedAt\":0,"
                + "\"channels\":[{\"key\":\"01/0C/v\",\"label\":\"Engine speed\",\"unit\":\"rpm\","
                + "\"decimals\":2000000000}],\"samples\":[[0,0,812.5]]}";
        Recording r = RecordingFile.read(new java.io.ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        // Checked first, so that a reader without the limit fails here and not by exhausting the test JVM.
        assertEquals(Recording.Channel.MAX_DECIMALS, r.channels().get(0).decimals());
        assertEquals("time [s],Engine speed [rpm]\n0.000,812.500000000000000\n", csv(r, CsvFormat.DEFAULT));
    }

    /** The same limit for a channel that does not come from a file. */
    @Test
    public void channelDecimalsAreLimitedHoweverTheChannelIsMade() throws Exception {
        Recording.Builder b = new Recording.Builder(0);
        int c = b.channel(new Recording.Channel(RecordingTestData.RPM, "Engine speed", "rpm", null,
                Integer.MAX_VALUE, ValueDefinition.Source.STANDARD));
        b.sample(0, c, 0.5, null);
        Recording r = b.build();
        assertEquals(Recording.Channel.MAX_DECIMALS, r.channels().get(0).decimals());
        assertEquals("time [s],Engine speed [rpm]\n0.000,0.500000000000000\n", csv(r, CsvFormat.DEFAULT));
    }

    /**
     * An Error inside the export (the case found was an OutOfMemoryError while formatting a
     * number) is reported like any other failure: it does not escape the background task.
     */
    @Test
    public void errorInsideTheExportIsReportedAsAFailureAndLeavesNoFile() {
        File target = new File(tmp.getRoot(), "error.csv");
        OutOfMemoryError thrown = new OutOfMemoryError("simulated");
        java.util.List<String> events = new java.util.ArrayList<>();
        Exception[] failed = {null};
        // Both executors run in place, so the Error thrown by onProgress comes up through the export.
        new CsvExportJob(RecordingTestData.sample(), CsvFormat.DEFAULT, Units.UnitSystem.METRIC, target)
                .start(Runnable::run, Runnable::run, new CsvExportJob.Callback() {
                    @Override
                    public void onProgress(int done, int total) {
                        events.add("progress");
                        throw thrown;
                    }

                    @Override
                    public void onFinished(File file, boolean shareAfterExport) {
                        events.add("finished");
                    }

                    @Override
                    public void onCancelled() {
                        events.add("cancelled");
                    }

                    @Override
                    public void onFailed(Exception error) {
                        events.add("failed");
                        failed[0] = error;
                    }
                });
        assertEquals(java.util.List.of("progress", "failed"), events);
        assertSame(thrown, failed[0].getCause());
        assertFalse(target.exists());
        assertFalse(new File(tmp.getRoot(), "error.csv.part").exists());
    }

    @Test
    public void failedExportReportsAndLeavesNoFile() throws IOException {
        File dir = tmp.newFolder("missing-parent");
        File target = new File(new File(dir, "not-there"), "x.csv");
        Exception[] failed = {null};
        new CsvExportJob(RecordingTestData.sample(), CsvFormat.DEFAULT, Units.UnitSystem.METRIC, target)
                .start(Runnable::run, Runnable::run, new CsvExportJob.Callback() {
                    @Override
                    public void onProgress(int done, int total) {
                    }

                    @Override
                    public void onFinished(File file, boolean shareAfterExport) {
                        fail("finished");
                    }

                    @Override
                    public void onCancelled() {
                        fail("cancelled");
                    }

                    @Override
                    public void onFailed(Exception error) {
                        failed[0] = error;
                    }
                });
        assertTrue(failed[0] instanceof IOException);
        assertFalse(target.exists());
    }
}
