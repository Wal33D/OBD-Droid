package com.obddroid.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.ui.settings.SettingDefinition.Kind;
import com.obddroid.ui.settings.SettingDefinition.Section;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * UI-SET-01: every entry of docs/ui-spec.md 3.2 exists with its key, type, choices and default.
 * UI-SET-08: a build without CoPilot shows the same table without the CoPilot and AI sections.
 */
public class SettingsCatalogTest {

    private static final Object NONE = null;
    private static final Set<String> EMPTY = Collections.emptySet();

    /** One row of the spec's table, written out by hand from the spec. */
    private static final class Row {
        final Section section;
        final String key;
        final Kind kind;
        final List<String> choices;
        final Object defaultValue;

        Row(Section section, String key, Kind kind, Object defaultValue, String... choices) {
            this.section = section;
            this.key = key;
            this.kind = kind;
            this.defaultValue = defaultValue;
            this.choices = Arrays.asList(choices);
        }
    }

    private static final Row[] TABLE = {
            new Row(Section.GENERAL, "measure_system", Kind.SINGLE_CHOICE, "0", "0", "1"),
            new Row(Section.GENERAL, "ui_immersive_mode", Kind.SWITCH, false),
            new Row(Section.GENERAL, "decode_vin_online", Kind.SWITCH, true), // from bead obd-0xuo
            new Row(Section.CONNECTION, "auto_reconnect_on_startup", Kind.SWITCH, true),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_host", Kind.TEXT, NONE),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_port", Kind.NUMBER, "8883"),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_prefix", Kind.TEXT, "obddroid/"),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_username", Kind.TEXT, NONE),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_password", Kind.SECRET, NONE),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_status", Kind.STATUS, NONE),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_client_id", Kind.TEXT, NONE),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_qos", Kind.SINGLE_CHOICE, "0", "0", "1", "2"),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_update_period", Kind.SINGLE_CHOICE, "30",
                    "5", "10", "30", "60"),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_retain", Kind.SWITCH, true),
            new Row(Section.REMOTE_TELEMETRY, "remote_telemetry_selected_items", Kind.VALUE_LIST, NONE),
            new Row(Section.CSV_EXPORT, "csv_field_separator", Kind.SINGLE_CHOICE, "comma",
                    "tab", "comma", "semicolon"),
            new Row(Section.CSV_EXPORT, "csv_line_separator", Kind.SINGLE_CHOICE, "lf", "cr", "lf", "crlf"),
            new Row(Section.CSV_EXPORT, "csv_quote_text", Kind.SWITCH, false),
            new Row(Section.CSV_EXPORT, "csv_share_after_export", Kind.SWITCH, false),
            new Row(Section.COPILOT, "copilot_enabled", Kind.SWITCH, false),
            new Row(Section.COPILOT, "appset_copilot_history", Kind.OPEN, NONE),
            new Row(Section.COPILOT, "appset_copilot_delete_all", Kind.ACTION, NONE),
            new Row(Section.COPILOT, "copilot_tts_enabled", Kind.SWITCH, true),
            new Row(Section.COPILOT, "copilot_voice", Kind.SINGLE_CHOICE, "alloy",
                    "alloy", "echo", "fable", "onyx", "nova", "shimmer"),
            new Row(Section.COPILOT, "copilot_tts_auto_play", Kind.SWITCH, true),
            new Row(Section.ADAPTER, "data_items", Kind.VALUE_LIST, NONE),
            new Row(Section.ADAPTER, "elm_custom_init_cmds", Kind.MULTILINE_TEXT, ""),
            new Row(Section.ADAPTER, "adaptive_timing_mode", Kind.SINGLE_CHOICE, "OFF",
                    "OFF", "ADAPTER", "ADAPTER_AGGRESSIVE", "APP"),
            new Row(Section.ADAPTER, "elm_reset_on_nrc", Kind.SWITCH, false),
            new Row(Section.ADAPTER, "data_disable_max", Kind.NUMBER, "3"),
            new Row(Section.ADAPTER, "elm_cmd_disable", Kind.MULTI_CHOICE, EMPTY,
                    "ATE", "ATL", "ATS", "ATH", "ATAT", "ATSP", "ATST", "ATSH", "ATCRA", "ATI", "AT@1",
                    "ATRV", "ATDPN"),
            new Row(Section.AI, "openai_api_key", Kind.SECRET, NONE),
            new Row(Section.AI, "ai_attach_scan_reports", Kind.SWITCH, true),
            new Row(Section.AI, "appset_ai_api_key_help", Kind.OPEN, NONE),
            new Row(Section.AI, "appset_ai_privacy", Kind.NOTE, NONE),
            new Row(Section.DEBUGGING, "logging_level", Kind.SINGLE_CHOICE, "INFO",
                    "OFF", "SEVERE", "WARNING", "INFO", "CONFIG", "FINE", "FINER", "FINEST", "ALL"),
    };

    @Test
    public void everyEntryOfTheSpecTableExistsInOrder() {
        List<SettingDefinition> all = SettingsCatalog.all();
        assertEquals(TABLE.length, all.size());
        for (int i = 0; i < TABLE.length; i++) {
            Row row = TABLE[i];
            SettingDefinition d = all.get(i);
            String where = "entry " + i + " " + row.key;
            assertEquals(where, row.key, d.key());
            assertEquals(where, row.section, d.section());
            assertEquals(where, row.kind, d.kind());
            assertEquals(where, row.choices, d.choiceValues());
            assertEquals(where, row.defaultValue, d.defaultValue());
            assertNotEquals(where, 0, d.titleRes());
        }
    }

    /** Nothing listens for a wake word, so no build offers a switch for one (obd-09e). */
    @Test
    public void thereIsNoWakeWordEntry() {
        for (SettingDefinition d : SettingsCatalog.all()) {
            assertNotEquals("copilot_wake_word", d.key());
        }
    }

    // ---- UI-SET-08 -----------------------------------------------------------------------

    @Test
    public void aBuildWithCoPilotShowsEveryEntry() {
        assertEquals(SettingsCatalog.all(), SettingsCatalog.forBuild(true));
        assertEquals(TABLE.length, SettingsCatalog.forBuild(true).size());
    }

    @Test
    public void aBuildWithoutCoPilotLeavesOutTheCoPilotAndAiSections() {
        List<String> expected = new ArrayList<>();
        int leftOut = 0;
        for (Row row : TABLE) {
            if (row.section == Section.COPILOT || row.section == Section.AI) {
                leftOut++;
            } else {
                expected.add(row.key);
            }
        }
        assertEquals("the spec table has 6 CoPilot and 4 AI entries", 10, leftOut);

        List<SettingDefinition> shown = SettingsCatalog.forBuild(false);
        List<String> keys = new ArrayList<>();
        for (SettingDefinition d : shown) {
            keys.add(d.key());
            assertNotEquals(d.key(), Section.COPILOT, d.section());
            assertNotEquals(d.key(), Section.AI, d.section());
            // the same entry as in a build with CoPilot, not a copy with other values
            assertSame(d.key(), SettingsCatalog.find(d.key()), d);
        }
        assertEquals(expected, keys);
        for (String hidden : new String[] {"copilot_enabled", "appset_copilot_history",
                "appset_copilot_delete_all", "copilot_tts_enabled", "copilot_voice", "copilot_tts_auto_play",
                "openai_api_key", "ai_attach_scan_reports", "appset_ai_api_key_help", "appset_ai_privacy"}) {
            assertFalse(hidden, keys.contains(hidden));
        }
    }

    @Test
    public void onlyTheCoPilotAndAiSectionsNeedCoPilot() {
        for (Section s : Section.values()) {
            assertEquals(s.name(), s == Section.COPILOT || s == Section.AI, SettingsCatalog.needsCoPilot(s));
        }
    }

    @Test
    public void inEitherBuildAnEntryDependsOnlyOnAnEntryThatIsShown() {
        for (boolean copilotBuilt : new boolean[] {true, false}) {
            List<SettingDefinition> shown = SettingsCatalog.forBuild(copilotBuilt);
            Set<String> keys = new HashSet<>();
            for (SettingDefinition d : shown) {
                keys.add(d.key());
            }
            for (SettingDefinition d : shown) {
                if (d.dependsOn() != null) {
                    assertTrue(d.key() + " depends on " + d.dependsOn(), keys.contains(d.dependsOn()));
                }
            }
        }
    }

    @Test
    public void theListsCannotBeChanged() {
        for (boolean copilotBuilt : new boolean[] {true, false}) {
            List<SettingDefinition> shown = SettingsCatalog.forBuild(copilotBuilt);
            try {
                shown.remove(0);
                fail("removed an entry, CoPilot built: " + copilotBuilt);
            } catch (UnsupportedOperationException expected) {
                // as it should be
            }
        }
    }

    @Test
    public void sectionsComeInSpecOrderAndEachOnce() {
        Section previous = null;
        for (SettingDefinition d : SettingsCatalog.all()) {
            if (previous != null && d.section() != previous) {
                assertTrue(d + " after " + previous, d.section().ordinal() > previous.ordinal());
            }
            previous = d.section();
        }
        for (Section s : Section.values()) {
            assertNotEquals(0, SettingsCatalog.sectionTitle(s));
        }
        assertNotEquals(0, SettingsCatalog.sectionNote(Section.ADAPTER));
    }

    @Test
    public void keysAreUniqueAndChoicesLabelled() {
        Set<String> keys = new HashSet<>();
        for (SettingDefinition d : SettingsCatalog.all()) {
            assertTrue("duplicate key " + d.key(), keys.add(d.key()));
            Set<String> values = new HashSet<>(d.choiceValues());
            assertEquals("duplicate choice in " + d.key(), d.choices().size(), values.size());
            for (SettingDefinition.Choice c : d.choices()) {
                assertTrue(c.value(), c.labelRes() != 0 || (c.literalLabel() != null && !c.literalLabel().isEmpty()));
            }
            if (d.kind() == Kind.SINGLE_CHOICE) {
                assertNotNull(d.key() + " default is a choice", d.choice((String) d.defaultValue()));
            }
        }
    }

    @Test
    public void secretsUseTheSecurePreferencesKeysAndStoreNothingPlain() {
        for (SettingDefinition d : SettingsCatalog.all()) {
            if (d.kind() == Kind.SECRET) {
                assertTrue(d.key(), d.key().equals("openai_api_key") || d.key().equals("remote_telemetry_password"));
                assertTrue(!d.storesPreference());
                assertNull(d.defaultValue());
            }
        }
    }

    @Test
    public void voiceDependsOnItsSwitch() {
        assertEquals("copilot_enabled", SettingsCatalog.find("copilot_voice").dependsOn());
        assertNull(SettingsCatalog.find("nope"));
    }

    @Test
    public void numbersHaveSensibleRanges() {
        SettingDefinition port = SettingsCatalog.find("remote_telemetry_port");
        assertEquals(1, port.minNumber());
        assertEquals(65535, port.maxNumber());
        assertTrue(SettingsController.acceptsNumber(port, "8883"));
        assertTrue(SettingsController.acceptsNumber(port, " 1883 "));
        assertTrue(!SettingsController.acceptsNumber(port, "0"));
        assertTrue(!SettingsController.acceptsNumber(port, "65536"));
        assertTrue(!SettingsController.acceptsNumber(port, "-1"));
        assertTrue(!SettingsController.acceptsNumber(port, "88a3"));
        assertTrue(!SettingsController.acceptsNumber(port, ""));
        assertTrue(!SettingsController.acceptsNumber(port, null));
        assertTrue(SettingsController.acceptsNumber(SettingsCatalog.find("data_disable_max"), "3"));
    }
}
