package com.obddroid.connection;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Settings kept in memory, for tests. A getter throws ClassCastException when the saved entry
 * has another type, as the platform's does; an edit takes effect on apply() and commit().
 * {@link #writes} counts the edits that were applied.
 */
public final class MemoryPreferences implements SharedPreferences {

    private final Map<String, Object> entries = new HashMap<>();

    /** How many edits were applied or committed. */
    public int writes;

    /** Saves an entry directly, without counting a write. */
    public MemoryPreferences with(String key, Object value) {
        entries.put(key, value);
        return this;
    }

    @Override
    public Map<String, ?> getAll() {
        return new HashMap<>(entries);
    }

    @SuppressWarnings("unchecked")
    private <T> T read(String key, T fallback) {
        Object saved = entries.get(key);
        return saved == null ? fallback : (T) saved;
    }

    @Override
    public String getString(String key, String defValue) {
        return (String) read(key, (Object) defValue);
    }

    @SuppressWarnings("unchecked")
    @Override
    public Set<String> getStringSet(String key, Set<String> defValues) {
        return (Set<String>) read(key, (Object) defValues);
    }

    @Override
    public int getInt(String key, int defValue) {
        return (Integer) read(key, (Object) defValue);
    }

    @Override
    public long getLong(String key, long defValue) {
        return (Long) read(key, (Object) defValue);
    }

    @Override
    public float getFloat(String key, float defValue) {
        return (Float) read(key, (Object) defValue);
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        return (Boolean) read(key, (Object) defValue);
    }

    @Override
    public boolean contains(String key) {
        return entries.containsKey(key);
    }

    @Override
    public Editor edit() {
        return new MemoryEditor();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
    }

    private final class MemoryEditor implements Editor {
        private final Map<String, Object> added = new HashMap<>();
        private final Set<String> removed = new HashSet<>();
        private boolean cleared;

        private Editor put(String key, Object value) {
            if (value == null) {
                return remove(key);
            }
            added.put(key, value);
            return this;
        }

        @Override
        public Editor putString(String key, String value) {
            return put(key, value);
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            return put(key, values == null ? null : new HashSet<>(values));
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
            removed.add(key);
            added.remove(key);
            return this;
        }

        @Override
        public Editor clear() {
            cleared = true;
            return this;
        }

        @Override
        public boolean commit() {
            if (cleared) {
                entries.clear();
            }
            entries.keySet().removeAll(removed);
            entries.putAll(added);
            writes++;
            return true;
        }

        @Override
        public void apply() {
            commit();
        }
    }
}
