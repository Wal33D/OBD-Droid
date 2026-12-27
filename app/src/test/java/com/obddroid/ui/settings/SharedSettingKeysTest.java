package com.obddroid.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.obddroid.R;
import com.obddroid.ui.model.UiPreferences;
import com.obddroid.ui.picker.PickerSettings;
import com.obddroid.ui.valueviews.ScreenWindow;
import com.obddroid.utils.FakeVinWeb;
import com.obddroid.utils.OnlineVinDecoding;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * The settings screen and the screens that follow its values use one preference key each
 * (ui-spec 2.8, 3.2; obd-1cy). Each test writes the way the settings screen does, under the key
 * of the entry in {@link SettingsCatalog}, and reads with the reader a screen uses.
 */
public class SharedSettingKeysTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final FakePrefs store = new FakePrefs();
    private final PreferenceValues settingsScreen = new SharedPreferenceValues(store);

    /** The one entry of the settings screen with this title. */
    private static SettingDefinition entry(int titleRes) {
        SettingDefinition found = null;
        for (SettingDefinition d : SettingsCatalog.all()) {
            if (d.titleRes() == titleRes) {
                assertNull("two entries share a title", found);
                found = d;
            }
        }
        assertNotNull(found);
        return found;
    }

    @Test
    public void homeAndThePickerFollowTheFullScreenSwitch() {
        String key = entry(R.string.appset_immersive).key();
        assertFalse(UiPreferences.immersive(store));
        assertFalse(PickerSettings.over(store).immersive());

        settingsScreen.putBoolean(key, true);
        assertTrue("Home", UiPreferences.immersive(store));
        assertTrue("adapter picker", PickerSettings.over(store).immersive());

        settingsScreen.putBoolean(key, false);
        assertFalse("Home", UiPreferences.immersive(store));
        assertFalse("adapter picker", PickerSettings.over(store).immersive());
    }

    @Test
    public void theValueScreensReadTheFullScreenSwitchUnderTheSameKey() {
        assertEquals(entry(R.string.appset_immersive).key(), ScreenWindow.PREF_IMMERSIVE);
    }

    @Test
    public void homeReadsEveryLogDetailChoice() {
        SettingDefinition logDetail = entry(R.string.appset_logging_level);
        assertNull("nothing chosen: the logger keeps its level", UiPreferences.storedLogLevel(store));
        assertEquals(9, logDetail.choiceValues().size());
        for (String choice : logDetail.choiceValues()) {
            settingsScreen.putString(logDetail.key(), choice);
            assertEquals(choice, Level.parse(choice), UiPreferences.storedLogLevel(store));
        }
        assertEquals(UiPreferences.logLevel(null), Level.parse((String) logDetail.defaultValue()));
    }

    @Test
    public void homeFollowsTheReconnectSwitch() {
        String key = entry(R.string.appset_auto_reconnect).key();
        assertTrue(UiPreferences.autoReconnect(store));
        settingsScreen.putBoolean(key, false);
        assertFalse(UiPreferences.autoReconnect(store));
    }

    /** obd-0xuo: the switch and the gate in front of the request to NHTSA agree. Invented VIN and answers. */
    @Test
    public void noVinGoesToNhtsaWhileTheSwitchIsOff() throws Exception {
        String vin = "TESTVN00300000001"; // invented
        SettingDefinition decodeOnline = entry(R.string.appset_decode_vin_online);
        FakeVinWeb web = new FakeVinWeb(folder.newFile());
        PreferenceValues screen = new SharedPreferenceValues(web.settings);
        assertEquals("nothing stored", OnlineVinDecoding.DEFAULT, decodeOnline.defaultValue());

        screen.putBoolean(decodeOnline.key(), false);
        web.newDecoder().decode(vin);
        assertEquals("off", Collections.emptyList(), web.requests);

        screen.putBoolean(decodeOnline.key(), true);
        web.newDecoder().decode(vin);
        assertEquals("on again", Collections.singletonList(vin), web.requests);
    }

    @Test
    public void eachSharedKeyHasOneName() {
        assertEquals("ui_immersive_mode", UiPreferences.KEY_IMMERSIVE);
        assertEquals(UiPreferences.KEY_IMMERSIVE, SettingKeys.IMMERSIVE_MODE);
        assertEquals(UiPreferences.KEY_IMMERSIVE, PickerSettings.KEY_IMMERSIVE);
        assertEquals("logging_level", UiPreferences.KEY_LOG_LEVEL);
        assertEquals(UiPreferences.KEY_LOG_LEVEL, SettingKeys.LOGGING_LEVEL);
        assertEquals("auto_reconnect_on_startup", UiPreferences.KEY_AUTO_RECONNECT);
        assertEquals(UiPreferences.KEY_AUTO_RECONNECT, SettingKeys.AUTO_RECONNECT_ON_STARTUP);
        assertEquals("decode_vin_online", OnlineVinDecoding.KEY);
        assertEquals(OnlineVinDecoding.KEY, SettingKeys.DECODE_VIN_ONLINE);
    }

    /** In-memory SharedPreferences; an edit takes effect on apply() and commit(). */
    private static final class FakePrefs implements SharedPreferences {
        private final Map<String, Object> data = new HashMap<>();

        @Override
        public Map<String, ?> getAll() {
            return new HashMap<>(data);
        }

        /** The stored value; like Android, a value of another type is a ClassCastException. */
        @SuppressWarnings("unchecked")
        private <T> T get(String key, T defValue) {
            Object v = data.get(key);
            return v == null ? defValue : (T) v;
        }

        @Override
        public String getString(String key, String defValue) {
            return get(key, defValue);
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            return get(key, defValues);
        }

        @Override
        public int getInt(String key, int defValue) {
            return get(key, defValue);
        }

        @Override
        public long getLong(String key, long defValue) {
            return get(key, defValue);
        }

        @Override
        public float getFloat(String key, float defValue) {
            return get(key, defValue);
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            return get(key, defValue);
        }

        @Override
        public boolean contains(String key) {
            return data.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new FakeEditor();
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        }

        private final class FakeEditor implements Editor {
            private final Map<String, Object> puts = new HashMap<>();

            private Editor put(String key, Object value) {
                puts.put(key, value);
                return this;
            }

            @Override
            public Editor putString(String key, String value) {
                return put(key, value);
            }

            @Override
            public Editor putStringSet(String key, Set<String> values) {
                return put(key, values);
            }

            @Override
            public Editor putInt(String key, int value) {
                return put(key, value);
            }

            @Override
            public Editor putLong(String key, long value) {
                return put(key, value);
            }

            @Override
            public Editor putFloat(String key, float value) {
                return put(key, value);
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                return put(key, value);
            }

            @Override
            public Editor remove(String key) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Editor clear() {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean commit() {
                data.putAll(puts);
                return true;
            }

            @Override
            public void apply() {
                commit();
            }
        }
    }
}
