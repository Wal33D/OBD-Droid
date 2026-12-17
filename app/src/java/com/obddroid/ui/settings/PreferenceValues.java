package com.obddroid.ui.settings;

import java.util.Set;

/**
 * The stored values the settings screen reads and writes: the app's default
 * {@link android.content.SharedPreferences} in the app ({@link SharedPreferenceValues}), a map in
 * tests. A getter returns the default when the key is missing or holds another type.
 */
public interface PreferenceValues {

    /** Hears changes. */
    interface Listener {
        /** The value under {@code key} was written or removed. */
        void onPreferenceChanged(String key);
    }

    boolean contains(String key);

    String getString(String key, String defaultValue);

    boolean getBoolean(String key, boolean defaultValue);

    long getLong(String key, long defaultValue);

    /** The stored set, or {@code defaultValue}; callers must not change the returned set. */
    Set<String> getStringSet(String key, Set<String> defaultValue);

    void putString(String key, String value);

    void putBoolean(String key, boolean value);

    void putStringSet(String key, Set<String> value);

    void remove(String key);

    void addListener(Listener listener);

    void removeListener(Listener listener);
}
