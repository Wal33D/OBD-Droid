package com.obddroid.ui.settings;

import static com.obddroid.ui.settings.FakeTexts.text;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.PidDefinition;
import com.obddroid.link.decode.PidField;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** UI-SET-05: the value lists offer every registered definition, store value keys, and read "none saved" as all. */
public class ValueChoicesTest {

    private static final String RPM = "01/0C/value";
    private static final String SPEED = "01/0D/value";
    private static final String GPS_SPEED = "01/F101/speed";
    private static final String CUSTOM_BOOST = "01/F120/boost";

    private final ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(0));
    private final FakePreferenceValues prefs = new FakePreferenceValues();
    private SettingsController controller;

    @Before
    public void setUp() {
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF101, "speed")
                .label("GPS speed").unitMetric("km/h").build());
        store.register(ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF120, "boost")
                .label("Boost").unitMetric("kPa").build());
        controller = new SettingsController(SettingsCatalog.all(), prefs, new FakeSecretStore(), new FakeTexts(),
                () -> ValueChoices.of(store));
    }

    private ValueChoices choices() {
        return ValueChoices.of(store);
    }

    @Test
    public void offersEveryStandardFieldExceptBitmapsThenEveryRegisteredDefinition() {
        ValueChoices c = choices();
        Set<String> keys = c.allKeys();
        PidTable table = PidTable.standard();
        int standard = 0;
        for (int pid : table.pids()) {
            PidDefinition def = table.definition(pid);
            for (PidField f : def.fields()) {
                String key = ValueKeys.format(com.obddroid.link.value.ValueKey.of(0x01, pid, f.key()));
                assertEquals(key, f.kind() != PidField.Kind.BITMAP, keys.contains(key));
                if (f.kind() != PidField.Kind.BITMAP) {
                    standard++;
                }
            }
        }
        assertTrue(keys.contains(RPM));
        assertFalse(keys.contains("01/00/value"));
        assertTrue(keys.contains(GPS_SPEED));
        assertTrue(keys.contains(CUSTOM_BOOST));
        assertEquals(standard + 2, keys.size());
        assertEquals("GPS speed", c.choices().get(c.choices().size() - 2).label());
        assertEquals("Boost", c.choices().get(c.choices().size() - 1).label());
    }

    @Test
    public void storedEntriesAreValueKeyStrings() {
        for (ValueChoices.Choice ch : choices().choices()) {
            assertEquals(ch.key(), ValueKeys.format(ValueKeys.parse(ch.key())));
        }
    }

    @Test
    public void aRegisteredOverrideOfAStandardValueReplacesItsLabelInPlace() {
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
                .label("Revs").build());
        ValueChoices c = choices();
        int index = 0;
        for (ValueChoices.Choice ch : c.choices()) {
            if (ch.key().equals(RPM)) {
                assertEquals("Revs", ch.label());
                break;
            }
            index++;
        }
        assertTrue(index < c.choices().size() - 2);
        assertEquals(choices().allKeys().size(), c.allKeys().size());
    }

    @Test
    public void nothingSavedMeansAll() {
        assertNull(controller.savedSelection("data_items"));
        assertEquals(choices().allKeys(), controller.selectedValues("data_items"));
        assertEquals(text(R.string.appset_described_value, text(R.string.appset_values_all),
                text(R.string.appset_data_items_descr)), controller.summary(controller.find("data_items")));
        assertEquals(text(R.string.appset_values_all),
                controller.summary(controller.find("remote_telemetry_selected_items")));
    }

    @Test
    public void savingSomeStoresTheirKeysAndTheSummaryCountsThem() {
        controller.saveSelectedValues("remote_telemetry_selected_items",
                new HashSet<>(Arrays.asList(SPEED, RPM, GPS_SPEED)));
        assertEquals(new LinkedHashSet<>(Arrays.asList(RPM, SPEED, GPS_SPEED)),
                prefs.getStringSet("remote_telemetry_selected_items", null));
        assertEquals(new LinkedHashSet<>(Arrays.asList(RPM, SPEED, GPS_SPEED)),
                controller.selectedValues("remote_telemetry_selected_items"));
        assertEquals(text(R.plurals.appset_values_some, 3, choices().allKeys().size()),
                controller.summary(controller.find("remote_telemetry_selected_items")));
    }

    /**
     * The ticks the list's dialog opens with after OK: the list keeps the user's ticks when the
     * save says they are the saved state, and is set from the saved selection otherwise.
     */
    private Set<String> ticksAfterOk(String key, Set<String> ticked) {
        return controller.saveSelectedValues(key, ticked) ? ticked : controller.selectedValues(key);
    }

    @Test
    public void untickingEverythingShowsEveryValueTickedAsTheSummarySays() {
        for (String key : Arrays.asList("data_items", "remote_telemetry_selected_items")) {
            controller.saveSelectedValues(key, Collections.singleton(RPM));

            Set<String> ticks = ticksAfterOk(key, Collections.<String>emptySet());

            assertEquals(key, choices().allKeys(), ticks);
            assertEquals(key, choices().allKeys(), controller.selectedValues(key));
            assertFalse(key, prefs.contains(key));
        }
        assertEquals(text(R.string.appset_values_all),
                controller.summary(controller.find("remote_telemetry_selected_items")));
        assertEquals(text(R.string.appset_described_value, text(R.string.appset_values_all),
                text(R.string.appset_data_items_descr)), controller.summary(controller.find("data_items")));
    }

    @Test
    public void aChoiceSavedAsTickedKeepsItsTicks() {
        Set<String> some = new HashSet<>(Arrays.asList(SPEED, RPM));
        assertTrue(controller.saveSelectedValues("data_items", some));
        assertEquals(some, controller.selectedValues("data_items"));
        assertTrue(controller.saveSelectedValues("data_items", new HashSet<>(choices().allKeys())));
        assertEquals(choices().allKeys(), controller.selectedValues("data_items"));
    }

    @Test
    public void choosingNoneMeansAllAsTheTelemetryManagerReadsIt() {
        controller.saveSelectedValues("data_items", Collections.singleton(RPM));
        controller.saveSelectedValues("data_items", Collections.<String>emptySet());
        assertFalse(prefs.contains("data_items"));
        assertEquals(choices().allKeys(), controller.selectedValues("data_items"));
        prefs.putStringSet("remote_telemetry_selected_items", Collections.<String>emptySet());
        assertEquals(choices().allKeys(), controller.selectedValues("remote_telemetry_selected_items"));
    }

    @Test
    public void choosingEveryValueRemovesTheSavedKey() {
        controller.saveSelectedValues("data_items", Collections.singleton(RPM));
        assertTrue(prefs.contains("data_items"));
        controller.saveSelectedValues("data_items", new HashSet<>(choices().allKeys()));
        assertFalse(prefs.contains("data_items"));
        assertEquals(choices().allKeys(), controller.selectedValues("data_items"));
    }

    @Test
    public void aSavedValueThatIsNotRegisteredNowStaysSaved() {
        controller.saveSelectedValues("data_items", new HashSet<>(Arrays.asList(RPM, GPS_SPEED)));
        store.unregister(com.obddroid.link.value.ValueKey.of(0x01, 0xF101, "speed"));
        assertEquals(Collections.singleton(RPM), controller.selectedValues("data_items"));
        controller.saveSelectedValues("data_items", new HashSet<>(Arrays.asList(RPM, SPEED)));
        assertEquals(new LinkedHashSet<>(Arrays.asList(RPM, SPEED, GPS_SPEED)),
                prefs.getStringSet("data_items", null));
    }

    @Test
    public void oldEngineItemKeysAreReadAsTheirPidsFields() {
        prefs.putStringSet("remote_telemetry_selected_items", new HashSet<>(Arrays.asList("0C.0.0", "0D.0.0")));
        assertEquals(new LinkedHashSet<>(Arrays.asList(RPM, SPEED)),
                controller.selectedValues("remote_telemetry_selected_items"));
        controller.saveSelectedValues("remote_telemetry_selected_items", new HashSet<>(Arrays.asList(RPM)));
        assertEquals(Collections.singleton(RPM), prefs.getStringSet("remote_telemetry_selected_items", null));
    }

    @Test
    public void aMnemonicInTheSelectionChoosesItsValue() {
        String mnemonic = store.definition(0x01, 0x0C, "value").mnemonic();
        prefs.putStringSet("data_items", Collections.singleton(mnemonic));
        assertEquals(Collections.singleton(RPM), controller.selectedValues("data_items"));
    }

    @Test
    public void unknownKeysInASavedSelectionAreIgnored() {
        prefs.putStringSet("data_items", new HashSet<>(Arrays.asList(RPM, "01/F1FF/gone", "junk")));
        assertEquals(Collections.singleton(RPM), controller.selectedValues("data_items"));
    }
}
