package com.obddroid.ui.picker;

import android.content.SharedPreferences;

import com.obddroid.ui.model.UiPreferences;

import java.util.HashMap;
import java.util.Map;

/**
 * The saved values the picker reads and writes, behind a small key-value backend so tests
 * need no Android preferences.
 *
 * <p>Keys kept from today's app (ui-spec 3.1, 3.7): {@code LAST_DEV_ADDRESS} (written by the
 * main screen, read here to mark the recent adapter), {@code device_nickname_<address>},
 * {@code DEVICE_ADDRESS} and {@code DEVICE_PORT} (int), {@code protocol} (the ELM327
 * protocol number as a decimal string, 0 = automatic), {@code comm_baudrate} and
 * {@code bt_secure_connection}. {@link #KEY_IMMERSIVE} is the immersive-mode key the settings
 * screen writes (ui-spec 2.8, 3.2), taken from {@link UiPreferences}.
 */
public final class PickerSettings {

    /** Key-value storage; the app uses SharedPreferences, tests a map. */
    public interface Backend {
        String getString(String key);

        Integer getInt(String key);

        Boolean getBoolean(String key);

        void putString(String key, String value);

        void putInt(String key, int value);

        void putBoolean(String key, boolean value);

        void remove(String key);
    }

    public static final String KEY_LAST_BLUETOOTH = "LAST_DEV_ADDRESS";
    public static final String KEY_NICKNAME_PREFIX = "device_nickname_";
    public static final String KEY_NETWORK_HOST = "DEVICE_ADDRESS";
    public static final String KEY_NETWORK_PORT = "DEVICE_PORT";
    public static final String KEY_PROTOCOL = "protocol";
    public static final String KEY_BAUD = "comm_baudrate";
    public static final String KEY_SECURE_BLUETOOTH = "bt_secure_connection";
    /** Hide the system bars (ui-spec 2.8); replaces the old screens' full-screen key. */
    public static final String KEY_IMMERSIVE = UiPreferences.KEY_IMMERSIVE;

    /** The usual address and port of ELM327 Wi-Fi adapters, used until the user saves others. */
    public static final String DEFAULT_HOST = "192.168.0.10";
    public static final int DEFAULT_PORT = 35000;
    public static final int DEFAULT_BAUD = 38400;

    /** Serial speeds offered for USB adapters, slowest first. */
    public static final int[] BAUD_CHOICES = {
            9600, 19200, 38400, 57600, 115200, 230400, 250000, 460800, 500000, 921600, 1000000, 2000000
    };

    private final Backend backend;

    public PickerSettings(Backend backend) {
        this.backend = backend;
    }

    /** Settings over the app's default preferences. */
    public static PickerSettings over(SharedPreferences prefs) {
        return new PickerSettings(new PreferencesBackend(prefs));
    }

    /** Settings over a map, for tests. */
    public static PickerSettings inMemory() {
        return new PickerSettings(new MapBackend());
    }

    public String lastBluetoothAddress() {
        return backend.getString(KEY_LAST_BLUETOOTH);
    }

    /** The user's name for a Bluetooth adapter, or null. */
    public String nickname(String address) {
        String n = backend.getString(KEY_NICKNAME_PREFIX + address);
        return n == null || n.trim().isEmpty() ? null : n.trim();
    }

    /** Saves a nickname; blank or null removes it. */
    public void setNickname(String address, String nickname) {
        if (nickname == null || nickname.trim().isEmpty()) {
            backend.remove(KEY_NICKNAME_PREFIX + address);
        } else {
            backend.putString(KEY_NICKNAME_PREFIX + address, nickname.trim());
        }
    }

    public String networkHost() {
        String h = backend.getString(KEY_NETWORK_HOST);
        return h == null || h.isEmpty() ? DEFAULT_HOST : h;
    }

    public int networkPort() {
        Integer p = backend.getInt(KEY_NETWORK_PORT);
        return p == null ? DEFAULT_PORT : p;
    }

    public void saveNetwork(String host, int port) {
        backend.putString(KEY_NETWORK_HOST, host);
        backend.putInt(KEY_NETWORK_PORT, port);
    }

    /** The preferred ELM327 protocol number, 0 (automatic) when unset or unreadable. */
    public int protocolNumber() {
        String s = backend.getString(KEY_PROTOCOL);
        if (s == null) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(s.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void setProtocolNumber(int number) {
        backend.putString(KEY_PROTOCOL, Integer.toString(number));
    }

    public int baudRate() {
        String s = backend.getString(KEY_BAUD);
        if (s == null) {
            return DEFAULT_BAUD;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return DEFAULT_BAUD;
        }
    }

    public void setBaudRate(int baud) {
        backend.putString(KEY_BAUD, Integer.toString(baud));
    }

    public boolean secureBluetooth() {
        Boolean b = backend.getBoolean(KEY_SECURE_BLUETOOTH);
        return b != null && b;
    }

    public void setSecureBluetooth(boolean secure) {
        backend.putBoolean(KEY_SECURE_BLUETOOTH, secure);
    }

    public boolean immersive() {
        Boolean b = backend.getBoolean(KEY_IMMERSIVE);
        return b != null && b;
    }

    /** SharedPreferences, read leniently: a value stored with another type counts as unset. */
    private static final class PreferencesBackend implements Backend {
        private final SharedPreferences prefs;

        PreferencesBackend(SharedPreferences prefs) {
            this.prefs = prefs;
        }

        private Object raw(String key) {
            return prefs.getAll().get(key);
        }

        @Override
        public String getString(String key) {
            Object o = raw(key);
            return o instanceof String ? (String) o : null;
        }

        @Override
        public Integer getInt(String key) {
            Object o = raw(key);
            return o instanceof Integer ? (Integer) o : null;
        }

        @Override
        public Boolean getBoolean(String key) {
            Object o = raw(key);
            return o instanceof Boolean ? (Boolean) o : null;
        }

        @Override
        public void putString(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        @Override
        public void putInt(String key, int value) {
            prefs.edit().putInt(key, value).apply();
        }

        @Override
        public void putBoolean(String key, boolean value) {
            prefs.edit().putBoolean(key, value).apply();
        }

        @Override
        public void remove(String key) {
            prefs.edit().remove(key).apply();
        }
    }

    /** A map, for tests. */
    static final class MapBackend implements Backend {
        final Map<String, Object> values = new HashMap<>();

        @Override
        public String getString(String key) {
            Object o = values.get(key);
            return o instanceof String ? (String) o : null;
        }

        @Override
        public Integer getInt(String key) {
            Object o = values.get(key);
            return o instanceof Integer ? (Integer) o : null;
        }

        @Override
        public Boolean getBoolean(String key) {
            Object o = values.get(key);
            return o instanceof Boolean ? (Boolean) o : null;
        }

        @Override
        public void putString(String key, String value) {
            values.put(key, value);
        }

        @Override
        public void putInt(String key, int value) {
            values.put(key, value);
        }

        @Override
        public void putBoolean(String key, boolean value) {
            values.put(key, value);
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }
    }
}
