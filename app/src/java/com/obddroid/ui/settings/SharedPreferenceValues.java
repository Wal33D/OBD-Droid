package com.obddroid.ui.settings;

import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** {@link PreferenceValues} over a {@link SharedPreferences} file. */
public final class SharedPreferenceValues implements PreferenceValues {

    private final SharedPreferences prefs;
    /** SharedPreferences keeps listeners weakly, so the wrappers are held here. */
    private final Map<Listener, SharedPreferences.OnSharedPreferenceChangeListener> listeners =
            new ConcurrentHashMap<>();

    public SharedPreferenceValues(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    @Override
    public boolean contains(String key) {
        return prefs.contains(key);
    }

    @Override
    public String getString(String key, String defaultValue) {
        try {
            return prefs.getString(key, defaultValue);
        } catch (ClassCastException e) {
            return defaultValue;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defaultValue) {
        try {
            return prefs.getBoolean(key, defaultValue);
        } catch (ClassCastException e) {
            return defaultValue;
        }
    }

    @Override
    public long getLong(String key, long defaultValue) {
        try {
            return prefs.getLong(key, defaultValue);
        } catch (ClassCastException e) {
            return defaultValue;
        }
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> defaultValue) {
        try {
            return prefs.getStringSet(key, defaultValue);
        } catch (ClassCastException e) {
            return defaultValue;
        }
    }

    @Override
    public void putString(String key, String value) {
        prefs.edit().putString(key, value).apply();
    }

    @Override
    public void putBoolean(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    @Override
    public void putStringSet(String key, Set<String> value) {
        prefs.edit().putStringSet(key, new HashSet<>(value)).apply();
    }

    @Override
    public void remove(String key) {
        prefs.edit().remove(key).apply();
    }

    @Override
    public void addListener(Listener listener) {
        SharedPreferences.OnSharedPreferenceChangeListener wrapper = (p, key) -> {
            if (key != null) {
                listener.onPreferenceChanged(key);
            }
        };
        if (listeners.putIfAbsent(listener, wrapper) == null) {
            prefs.registerOnSharedPreferenceChangeListener(wrapper);
        }
    }

    @Override
    public void removeListener(Listener listener) {
        SharedPreferences.OnSharedPreferenceChangeListener wrapper = listeners.remove(listener);
        if (wrapper != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(wrapper);
        }
    }
}
