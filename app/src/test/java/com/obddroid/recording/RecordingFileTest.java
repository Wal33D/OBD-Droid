package com.obddroid.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.value.ValueDefinition;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TimeZone;

/** docs/ui-spec.md 3.9: UI-EXP-04 and the file locations. */
public class RecordingFileTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static String text(Recording r) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RecordingFile.write(r, out);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Recording read(String json) throws Exception {
        return RecordingFile.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void uiExp04_saveThenLoadRoundTripsDefinitionsAndSamples() throws Exception {
        Recording original = RecordingTestData.sample();
        File file = new File(tmp.getRoot(), "a.obdrec");
        RecordingFile.save(original, file);
        assertFalse(new File(tmp.getRoot(), "a.obdrec.part").exists());

        Recording loaded = RecordingFile.load(file);
        assertEquals(original, loaded);
        assertEquals(original.startedAtEpochMillis(), loaded.startedAtEpochMillis());
        assertEquals(RecordingTestData.COOLANT, loaded.channels().get(1).key());
        assertEquals(0x7E8, loaded.channels().get(1).key().ecu());
        assertEquals("°C", loaded.channels().get(1).unitMetric());
        assertEquals(1, loaded.channels().get(1).decimals());
        assertEquals("Closed loop", loaded.samples().get(2).text());
        assertTrue(Double.isNaN(loaded.samples().get(4).value()));
        assertNull(loaded.samples().get(4).text());
    }

    @Test
    public void uiExp04_sensorChannelKeepsSourceAndImperialUnit() throws Exception {
        Recording loaded = read(text(RecordingTestData.withSensor()));
        Recording.Channel c = loaded.channels().get(0);
        assertEquals(ValueDefinition.Source.SENSOR, c.source());
        assertEquals("mph", c.unitImperial());
        assertEquals(RecordingTestData.withSensor(), loaded);
    }

    @Test
    public void uiExp04_fileStartsWithFormatAndVersion() throws Exception {
        String json = text(RecordingTestData.sample());
        assertTrue(json, json.startsWith("{\"format\":\"obddroid-recording\",\"version\":1,"));
        assertTrue(json, json.contains("\"key\":\"01/05/value@7E8\""));
    }

    @Test
    public void uiExp04_emptyRecordingRoundTrips() throws Exception {
        Recording empty = new Recording.Builder(5).build();
        assertEquals(empty, read(text(empty)));
    }

    @Test
    public void uiExp04_unknownVersionIsAnError() throws Exception {
        expectFormatError("{\"format\":\"obddroid-recording\",\"version\":2,\"startedAt\":0,"
                + "\"channels\":[],\"samples\":[]}", "version 2");
    }

    @Test
    public void uiExp04_brokenBodiesAreErrorsNotCrashes() throws Exception {
        String good = text(RecordingTestData.sample());
        String[] broken = {
            "",
            "not json at all",
            "[]",
            "{\"format\":\"something-else\",\"version\":1}",
            "{\"version\":1,\"channels\":[],\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"channels\":[],\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"version\":\"one\",\"channels\":[],\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[{\"key\":\"nonsense\"}],\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[{\"key\":\"01/0C/v\",\"source\":\"MAGIC\"}],"
                    + "\"samples\":[]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[],\"samples\":[[0,0,1]]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[{\"key\":\"01/0C/v\"}],"
                    + "\"samples\":[[-5,0,1]]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[{\"key\":\"01/0C/v\"}],"
                    + "\"samples\":[[0,0,\"fast\"]]}",
            "{\"format\":\"obddroid-recording\",\"version\":1,\"channels\":[{\"key\":\"01/0C/v\"},{\"key\":\"01/0C/v\"}],"
                    + "\"samples\":[]}",
            good.substring(0, good.length() / 2),
            good + "{}",
        };
        for (String json : broken) {
            expectFormatError(json, null);
        }
    }

    private static String withDecimals(String decimals) {
        return "{\"format\":\"obddroid-recording\",\"version\":1,\"startedAt\":0,"
                + "\"channels\":[{\"key\":\"01/0C/v\",\"decimals\":" + decimals + "}],\"samples\":[[0,0,1.5]]}";
    }

    /** The count goes into a number format, so a wild one in a file must not get past the reader. */
    @Test
    public void uiExp04_decimalsOutsideTheRangeAreBroughtIntoIt() throws Exception {
        assertEquals(15, Recording.Channel.MAX_DECIMALS);
        assertEquals(15, read(withDecimals("2000000000")).channels().get(0).decimals());
        assertEquals(15, read(withDecimals("16")).channels().get(0).decimals());
        assertEquals(15, read(withDecimals("15")).channels().get(0).decimals());
        assertEquals(3, read(withDecimals("3")).channels().get(0).decimals());
        assertEquals(0, read(withDecimals("-2000000000")).channels().get(0).decimals());
    }

    @Test
    public void uiExp04_decimalsThatAreNotAWholeNumberAreAnError() throws Exception {
        for (String decimals : new String[] {"2.5", "1e30", "2147483648", "\"many\"", "null", "[2]"}) {
            expectFormatError(withDecimals(decimals), null);
        }
    }

    @Test
    public void unknownMembersAreSkipped() throws Exception {
        Recording r = read("{\"format\":\"obddroid-recording\",\"version\":1,\"note\":{\"a\":[1,2]},\"startedAt\":7,"
                + "\"channels\":[{\"key\":\"01/0C/v\",\"colour\":\"red\"}],\"samples\":[[10,0,1.5,\"x\",\"extra\"]]}");
        assertEquals(7, r.startedAtEpochMillis());
        assertEquals("v", r.channels().get(0).label());
        assertEquals(1.5, r.samples().get(0).value(), 0);
        assertEquals("x", r.samples().get(0).text());
    }

    @Test
    public void failedSaveLeavesNoFile() throws Exception {
        File file = new File(new File(tmp.getRoot(), "missing"), "a.obdrec");
        try {
            RecordingFile.save(RecordingTestData.sample(), file);
            fail("saved into a missing folder");
        } catch (java.io.IOException expected) {
            // refused
        }
        assertFalse(file.exists());
    }

    @Test
    public void fileNamesAreSortableAndLocaleFree() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        assertEquals("recording-20251217-080000.obdrec", AppFiles.recordingFileName(1_765_958_400_000L, utc));
        assertEquals("values-20251217-080000.csv", AppFiles.csvFileName(1_765_958_400_000L, utc));
    }

    @Test
    public void providerPathsCoverRecordingsExportsAndTheOtherSharedFolders() throws Exception {
        File xml = new File("src/main/res/xml/obddroid_file_paths.xml");
        assertTrue("paths file not found from " + new File(".").getAbsolutePath(), xml.isFile());
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        org.w3c.dom.Element root = f.newDocumentBuilder().parse(xml).getDocumentElement();
        assertEquals("paths", root.getTagName());
        org.w3c.dom.NodeList entries = root.getChildNodes();
        java.util.List<String> found = new java.util.ArrayList<>();
        for (int i = 0; i < entries.getLength(); i++) {
            if (entries.item(i) instanceof org.w3c.dom.Element) {
                org.w3c.dom.Element e = (org.w3c.dom.Element) entries.item(i);
                found.add(e.getTagName() + ":" + e.getAttribute("path"));
            }
        }
        for (String needed : Arrays.asList("files-path:" + AppFiles.RECORDINGS_DIR + "/",
                "files-path:" + AppFiles.EXPORTS_DIR + "/", "cache-path:.", "external-files-path:.")) {
            assertTrue(needed + " in " + found, found.contains(needed));
        }
        assertFalse("no whole-storage root: " + found, found.contains("external-path:.")
                || found.contains("root-path:.") || found.contains("files-path:."));
    }

    private static void expectFormatError(String json, String messagePart) throws Exception {
        try {
            read(json);
            fail("accepted: " + json);
        } catch (RecordingFormatException e) {
            if (messagePart != null) {
                assertTrue(e.getMessage(), e.getMessage().contains(messagePart));
            }
        }
    }
}
