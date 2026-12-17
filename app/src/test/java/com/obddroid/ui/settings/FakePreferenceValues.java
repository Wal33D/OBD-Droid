package com.obddroid.ui.settings;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** {@link PreferenceValues} in a map, telling listeners of each write like SharedPreferences does. */
final class FakePreferenceValues implements PreferenceValues {

    final Map<String, Object> values = new HashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    @Override
    public boolean contains(String key) {
        return values.containsKey(key);
    }

    @Override
    public String getString(String key, String defaultValue) {
        Object v = values.get(key);
        return v instanceof String ? (String) v : defaultValue;
    }

    @Override
    public boolean getBoolean(String key, boolean defaultValue) {
        Object v = values.get(key);
        return v instanceof Boolean ? (Boolean) v : defaultValue;
    }

    @Override
    public long getLong(String key, long defaultValue) {
        Object v = values.get(key);
        return v instanceof Long ? (Long) v : defaultValue;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> defaultValue) {
        Object v = values.get(key);
        return v instanceof Set ? (Set<String>) v : defaultValue;
    }

    @Override
    public void putString(String key, String value) {
        put(key, value);
    }

    @Override
    public void putBoolean(String key, boolean value) {
        put(key, value);
    }

    @Override
    public void putStringSet(String key, Set<String> value) {
        put(key, new LinkedHashSet<>(value));
    }

    void putLong(String key, long value) {
        put(key, value);
    }

    @Override
    public void remove(String key) {
        values.remove(key);
        tell(key);
    }

    @Override
    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    @Override
    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    int listenerCount() {
        return listeners.size();
    }

    private void put(String key, Object value) {
        values.put(key, value);
        tell(key);
    }

    private void tell(String key) {
        for (Listener l : listeners) {
            l.onPreferenceChanged(key);
        }
    }
}
