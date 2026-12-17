package com.obddroid.ui.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.obddroid.link.value.ValueKey;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Keeps the {@link DisplayPreferences} of each value, by {@link ValueKey} (docs/ui-spec.md
 * 2.4). The app owns this store; {@code com.obddroid.link} knows nothing of it.
 *
 * <p>Each value with a change is one small JSON entry. Listeners hear every save and reset at
 * once, on the thread that made the change, so every screen showing the value can redraw it
 * (ui-spec 3.6). Use {@link #shared(android.content.Context)} in the app so that all screens see one store.
 * Thread-safe.
 */
public final class DisplayPreferencesStore {

    /** Where the entries are kept: a {@link SharedPreferences} file in the app, a map in tests. */
    public interface Backend {
        /** The stored text under the name, or null. */
        String get(String name);

        void put(String name, String value);

        void remove(String name);
    }

    /** Hears changes. */
    public interface Listener {
        /** The preferences of {@code key} were saved or reset. */
        void onDisplayPreferencesChanged(ValueKey key);
    }

    /** The {@link SharedPreferences} file the app's store uses. */
    public static final String PREFERENCES_FILE = "obddroid_display_preferences";

    private static final String ENTRY_PREFIX = "display:";
    private static final String COLOUR = "colour";
    private static final String LABEL = "label";
    private static final String SCALE_MIN = "scaleMin";
    private static final String SCALE_MAX = "scaleMax";

    private static DisplayPreferencesStore shared;

    private final Backend backend;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public DisplayPreferencesStore(Backend backend) {
        if (backend == null) {
            throw new NullPointerException("backend");
        }
        this.backend = backend;
    }

    /** The app's one store, kept in {@link #PREFERENCES_FILE}. */
    public static synchronized DisplayPreferencesStore shared(android.content.Context context) {
        if (shared == null) {
            android.content.SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFERENCES_FILE, android.content.Context.MODE_PRIVATE);
            shared = new DisplayPreferencesStore(preferencesBackend(prefs));
        }
        return shared;
    }

    /** A backend over a {@link SharedPreferences} file. */
    public static Backend preferencesBackend(final android.content.SharedPreferences prefs) {
        return new Backend() {
            @Override
            public String get(String name) {
                return prefs.getString(name, null);
            }

            @Override
            public void put(String name, String value) {
                prefs.edit().putString(name, value).apply();
            }

            @Override
            public void remove(String name) {
                prefs.edit().remove(name).apply();
            }
        };
    }

    /** A backend held in memory, for tests and previews. */
    public static Backend memoryBackend() {
        final Map<String, String> map = new HashMap<>();
        return new Backend() {
            @Override
            public synchronized String get(String name) {
                return map.get(name);
            }

            @Override
            public synchronized void put(String name, String value) {
                map.put(name, value);
            }

            @Override
            public synchronized void remove(String name) {
                map.remove(name);
            }
        };
    }

    /** The preferences of a value; {@link DisplayPreferences#NONE} when nothing is stored. */
    public DisplayPreferences get(ValueKey key) {
        String json;
        synchronized (this) {
            json = backend.get(entryName(key));
        }
        return json == null ? DisplayPreferences.NONE : decode(json);
    }

    /**
     * Stores the preferences of a value and tells the listeners. Saving
     * {@link DisplayPreferences#isEmpty() empty} preferences is a {@link #reset}.
     *
     * @throws IllegalArgumentException if the scale is not valid
     *     ({@link DisplayPreferences#hasValidScale()})
     */
    public void save(ValueKey key, DisplayPreferences preferences) {
        if (preferences == null || preferences.isEmpty()) {
            reset(key);
            return;
        }
        if (!preferences.hasValidScale()) {
            throw new IllegalArgumentException("scale minimum must be below maximum: " + preferences);
        }
        synchronized (this) {
            backend.put(entryName(key), encode(preferences));
        }
        notifyChanged(key);
    }

    /** Removes everything stored for a value, so it shows with its defaults, and tells the listeners. */
    public void reset(ValueKey key) {
        synchronized (this) {
            backend.remove(entryName(key));
        }
        notifyChanged(key);
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged(ValueKey key) {
        for (Listener l : listeners) {
            try {
                l.onDisplayPreferencesChanged(key);
            } catch (RuntimeException e) {
                // One failing screen must not keep the others from updating.
            }
        }
    }

    static String entryName(ValueKey key) {
        return ENTRY_PREFIX + ValueKeys.format(key);
    }

    static String encode(DisplayPreferences p) {
        JsonObject o = new JsonObject();
        if (p.colour() != null) {
            o.add(COLOUR, new JsonPrimitive(String.format(java.util.Locale.ROOT, "#%08X", p.colour())));
        }
        if (p.label() != null) {
            o.add(LABEL, new JsonPrimitive(p.label()));
        }
        if (!Double.isNaN(p.scaleMin())) {
            o.add(SCALE_MIN, new JsonPrimitive(p.scaleMin()));
        }
        if (!Double.isNaN(p.scaleMax())) {
            o.add(SCALE_MAX, new JsonPrimitive(p.scaleMax()));
        }
        return o.toString();
    }

    /** Reads an entry; a damaged entry reads as {@link DisplayPreferences#NONE}, never as an error. */
    static DisplayPreferences decode(String json) {
        try {
            JsonElement e = JsonParser.parseString(json);
            if (!e.isJsonObject()) {
                return DisplayPreferences.NONE;
            }
            JsonObject o = e.getAsJsonObject();
            return new DisplayPreferences(colour(o), string(o, LABEL), number(o, SCALE_MIN), number(o, SCALE_MAX));
        } catch (RuntimeException e) {
            return DisplayPreferences.NONE;
        }
    }

    private static Integer colour(JsonObject o) {
        String s = string(o, COLOUR);
        if (s == null || !s.startsWith("#") || s.length() != 9) {
            return null;
        }
        try {
            return (int) Long.parseLong(s.substring(1), 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String string(JsonObject o, String name) {
        JsonElement e = o.get(name);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static double number(JsonObject o, String name) {
        JsonElement e = o.get(name);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return Double.NaN;
        }
        return e.getAsDouble();
    }
}
