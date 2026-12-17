package com.obddroid.ui.settings;

/**
 * Where the settings screen keeps secrets: {@code SecurePreferences} in the app
 * ({@link SecurePreferencesSecretStore}), a map in tests. A secret is written and cleared here,
 * and never read back for display.
 */
public interface SecretStore {

    /** True when a non-empty secret is stored under the key. */
    boolean isSet(String key);

    void set(String key, String value);

    void clear(String key);
}
