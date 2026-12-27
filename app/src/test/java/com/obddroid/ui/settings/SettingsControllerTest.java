package com.obddroid.ui.settings;

import static com.obddroid.ui.settings.FakeTexts.text;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/** UI-SET-02, -03, -04, -06 and -08 (the rules on the shorter list), and the summaries of the other entry kinds. */
public class SettingsControllerTest {

    private final FakePreferenceValues prefs = new FakePreferenceValues();
    private final FakeSecretStore secrets = new FakeSecretStore();
    private final SettingsController controller = new SettingsController(SettingsCatalog.all(), prefs, secrets,
            new FakeTexts(), () -> ValueChoices.of(new ValueStore(PidTable.standard(), new VirtualClock(0))));

    private String summary(String key) {
        return controller.summary(controller.find(key));
    }

    /** Sets the secret and returns what the user was told, which is one message each time. */
    private int setSecret(String key, String value) {
        List<Integer> told = new ArrayList<>();
        controller.setSecret(key, value, told::add);
        assertEquals("messages for " + key, 1, told.size());
        return told.get(0);
    }

    // ---- UI-SET-02 -----------------------------------------------------------------------

    @Test
    public void textSummaryShowsTheValueOrNotSetAndFollowsChanges() {
        assertEquals(text(R.string.appset_not_set), summary("remote_telemetry_host"));
        prefs.putString("remote_telemetry_host", "mqtt.example.org");
        assertEquals("mqtt.example.org", summary("remote_telemetry_host"));
        prefs.putString("remote_telemetry_host", "  ");
        assertEquals(text(R.string.appset_not_set), summary("remote_telemetry_host"));
    }

    @Test
    public void textSummaryShowsTheDefaultBeforeAnythingIsSaved() {
        assertEquals("obddroid/", summary("remote_telemetry_prefix"));
        assertEquals(text(R.string.appset_described_value, "8883", text(R.string.appset_remote_port_descr)),
                summary("remote_telemetry_port"));
        prefs.putString("remote_telemetry_port", "1883");
        assertEquals(text(R.string.appset_described_value, "1883", text(R.string.appset_remote_port_descr)),
                summary("remote_telemetry_port"));
    }

    @Test
    public void choiceSummaryShowsTheChosenLabel() {
        assertEquals(text(R.string.appset_measure_metric), summary("measure_system"));
        prefs.putString("measure_system", "1");
        assertEquals(text(R.string.appset_measure_imperial), summary("measure_system"));
        assertEquals(text(R.string.appset_seconds_30), summary("remote_telemetry_update_period"));
        prefs.putString("remote_telemetry_update_period", "5");
        assertEquals(text(R.string.appset_seconds_5), summary("remote_telemetry_update_period"));
        assertEquals("Alloy", summary("copilot_voice"));
        prefs.putString("copilot_voice", "nova");
        assertEquals("Nova", summary("copilot_voice"));
    }

    @Test
    public void choiceSummaryShowsAnUnknownStoredValueAsIs() {
        prefs.putString("adaptive_timing_mode", "2");
        assertEquals("2", summary("adaptive_timing_mode"));
    }

    @Test
    public void multipleChoiceSummaryListsTheChosenInListOrder() {
        assertEquals(text(R.string.appset_none), summary("elm_cmd_disable"));
        prefs.putStringSet("elm_cmd_disable", new LinkedHashSet<>(Arrays.asList("ATSP", "ATE")));
        assertEquals("ATE, ATSP", summary("elm_cmd_disable"));
    }

    @Test
    public void commandLinesSummaryCountsAndListsThem() {
        String descr = text(R.string.appset_custom_init_descr);
        assertEquals(text(R.string.appset_described_value, text(R.string.appset_none), descr),
                summary("elm_custom_init_cmds"));
        prefs.putString("elm_custom_init_cmds", "ATSH7E0\n\n  ATCAF0 \r\n");
        assertEquals(text(R.string.appset_described_value, text(R.plurals.appset_lines, 2, "ATSH7E0; ATCAF0"), descr),
                summary("elm_custom_init_cmds"));
    }

    @Test
    public void switchSummaryIsItsDescription() {
        assertEquals(text(R.string.appset_immersive_descr), summary("ui_immersive_mode"));
    }

    @Test
    public void statusSummaryShowsTheLastAttempt() {
        assertEquals(text(R.string.appset_remote_status_never), summary("remote_telemetry_status"));
        prefs.putString("remote_telemetry_last_status_code", "failure");
        prefs.putString("remote_telemetry_last_status_message", "Connection refused");
        prefs.putLong("remote_telemetry_last_status_time", 1234L);
        assertEquals(text(R.string.appset_remote_status_line_message, text(R.string.appset_remote_status_failure),
                "t1234", "Connection refused"), summary("remote_telemetry_status"));
        prefs.putString("remote_telemetry_last_status_code", "success");
        prefs.putString("remote_telemetry_last_status_message", "");
        assertEquals(text(R.string.appset_remote_status_line, text(R.string.appset_remote_status_success), "t1234"),
                summary("remote_telemetry_status"));
    }

    @Test
    public void everyEntryHasASummary() {
        for (SettingDefinition d : SettingsCatalog.all()) {
            assertFalse(d.key(), controller.summary(d).isEmpty());
        }
    }

    @Test
    public void aBuildWithoutCoPilotHasASummaryForEveryEntryItShowsAndNoCoPilotOrAiEntry() {
        SettingsController withoutCoPilot = new SettingsController(SettingsCatalog.forBuild(false), prefs, secrets,
                new FakeTexts(), () -> ValueChoices.of(new ValueStore(PidTable.standard(), new VirtualClock(0))));
        assertFalse(withoutCoPilot.definitions().isEmpty());
        for (SettingDefinition d : withoutCoPilot.definitions()) {
            assertFalse(d.key(), withoutCoPilot.summary(d).isEmpty());
            assertTrue(d.key(), withoutCoPilot.isEnabled(d));
        }
        assertNull(withoutCoPilot.find("openai_api_key"));
        assertNull(withoutCoPilot.find("copilot_enabled"));
        assertNull(withoutCoPilot.find("appset_copilot_history"));
        assertTrue(withoutCoPilot.dependents("copilot_enabled").isEmpty());
        assertNotNull(withoutCoPilot.find("remote_telemetry_password"));
        assertNotNull(withoutCoPilot.find("logging_level"));
    }

    @Test
    public void aValueOfAnotherTypeFallsBackToTheDefault() {
        prefs.values.put("remote_telemetry_qos", 1); // an int, as an old screen might have stored
        assertEquals(text(R.string.appset_remote_qos_0), summary("remote_telemetry_qos"));
    }

    // ---- UI-SET-03 -----------------------------------------------------------------------

    @Test
    public void passwordGoesToTheSecretStoreAndNoPlainCopyStays() {
        prefs.putString("remote_telemetry_password", "plain-old-copy");
        setSecret("remote_telemetry_password", "s3cret pass ");
        assertEquals("s3cret pass ", secrets.secrets.get("remote_telemetry_password"));
        assertFalse(prefs.contains("remote_telemetry_password"));
        String summary = summary("remote_telemetry_password");
        assertEquals(text(R.string.appset_secret_set), summary);
        assertFalse(summary.contains("s3cret"));
    }

    @Test
    public void apiKeyGoesToTheSecretStoreTrimmedAndIsNeverShown() {
        assertEquals(text(R.string.appset_secret_not_set), summary("openai_api_key"));
        setSecret("openai_api_key", "  sk-test-123  ");
        assertEquals("sk-test-123", secrets.secrets.get("openai_api_key"));
        assertTrue(prefs.values.isEmpty());
        assertFalse(summary("openai_api_key").contains("sk-test"));
        assertEquals(text(R.string.appset_secret_set), summary("openai_api_key"));
    }

    @Test
    public void anEmptySecretRemovesIt() {
        setSecret("openai_api_key", "sk-test-123");
        setSecret("openai_api_key", "   ");
        assertFalse(secrets.secrets.containsKey("openai_api_key"));
        assertEquals(text(R.string.appset_secret_not_set), summary("openai_api_key"));
        assertTrue(prefs.values.isEmpty());
    }

    // ---- UI-SET-03a ----------------------------------------------------------------------

    @Test
    public void aSecretThatCouldNotBeSavedIsReportedAndTheOldOneStays() {
        for (String key : new String[] {"openai_api_key", "remote_telemetry_password"}) {
            secrets.saves = true;
            assertEquals(key, R.string.appset_secret_saved, setSecret(key, "invented-old"));
            secrets.saves = false;
            assertEquals(key, R.string.appset_secret_not_saved, setSecret(key, "invented-new"));
            assertEquals(key, "invented-old", secrets.secrets.get(key));
        }
    }

    @Test
    public void thePlainCopyStaysUntilTheSecretIsReallySaved() {
        for (String key : new String[] {"openai_api_key", "remote_telemetry_password"}) {
            prefs.putString(key, "invented-plain");
            secrets.saves = false;
            setSecret(key, "invented-new");
            assertEquals(key, "invented-plain", prefs.getString(key, null));
            secrets.saves = true;
            setSecret(key, "invented-new");
            assertFalse(key, prefs.contains(key));
        }
    }

    @Test
    public void removingASecretSaysSoAndRemovesThePlainCopy() {
        prefs.putString("openai_api_key", "invented-plain");
        assertEquals(R.string.appset_secret_removed, setSecret("openai_api_key", " "));
        assertFalse(prefs.contains("openai_api_key"));
        assertEquals(R.string.appset_secret_removed, setSecret("openai_api_key", null));
    }

    // ---- UI-SET-03b ----------------------------------------------------------------------

    private static int weakSecretsNotes(SettingsController c) {
        int n = 0;
        for (SettingDefinition d : c.definitions()) {
            if (d.titleRes() == R.string.appset_weak_secrets) {
                n++;
            }
        }
        return n;
    }

    @Test
    public void aPhoneWithoutAKeyStoreSaysOnceThatSecretsAreWeaklyProtected() {
        for (boolean copilotBuilt : new boolean[] {true, false}) {
            List<SettingDefinition> entries = SettingsCatalog.forBuild(copilotBuilt);
            FakeSecretStore weak = new FakeSecretStore();
            weak.keystore = false;
            SettingsController c = new SettingsController(entries, prefs, weak, new FakeTexts(), null);
            assertEquals(1, weakSecretsNotes(c));
            SettingDefinition note = c.definitions().get(0);
            assertEquals(SettingDefinition.Kind.NOTE, note.kind());
            assertEquals(text(R.string.appset_weak_secrets_descr), c.summary(note));
            assertEquals("the other entries keep their order", entries,
                    c.definitions().subList(1, c.definitions().size()));

            SettingsController strong = new SettingsController(entries, prefs, new FakeSecretStore(),
                    new FakeTexts(), null);
            assertEquals(0, weakSecretsNotes(strong));
            assertEquals(entries, strong.definitions());
        }
    }

    @Test
    public void aPhoneWithoutAKeyStoreNeverSaysSavedSecurely() {
        secrets.keystore = false;
        assertEquals(text(R.string.appset_secret_not_set), summary("openai_api_key"));
        assertEquals(R.string.appset_secret_saved_weak, setSecret("openai_api_key", "invented-key"));
        assertEquals(text(R.string.appset_secret_set_weak), summary("openai_api_key"));
    }

    // ---- UI-SET-04 -----------------------------------------------------------------------

    @Test
    public void copilotOffDisablesTheVoice() {
        SettingDefinition voice = controller.find("copilot_voice");
        assertFalse(controller.isEnabled(voice));
        prefs.putBoolean("copilot_enabled", true);
        assertTrue(controller.isEnabled(voice));
        prefs.putBoolean("copilot_enabled", false);
        assertFalse(controller.isEnabled(voice));
        assertEquals(Arrays.asList(voice), controller.dependents("copilot_enabled"));
    }

    @Test
    public void entriesWithoutASwitchAreAlwaysEnabled() {
        assertTrue(controller.isEnabled(controller.find("measure_system")));
        assertTrue(controller.isEnabled(controller.find("copilot_enabled")));
    }

    // ---- UI-SET-06 -----------------------------------------------------------------------

    @Test
    public void deleteAllAsksFirstAndDoesNothingOnCancel() {
        List<Runnable> asked = new ArrayList<>();
        int[] deleted = {0};
        controller.deleteAllConversations(asked::add, () -> deleted[0]++);
        assertEquals(1, asked.size());
        assertEquals("nothing deleted before the answer", 0, deleted[0]);
        // The user cancels: the confirmation is dropped without running it.
        asked.clear();
        assertEquals(0, deleted[0]);
    }

    @Test
    public void deleteAllDeletesOnceTheUserAgrees() {
        int[] deleted = {0};
        controller.deleteAllConversations(Runnable::run, () -> deleted[0]++);
        assertEquals(1, deleted[0]);
    }
}
