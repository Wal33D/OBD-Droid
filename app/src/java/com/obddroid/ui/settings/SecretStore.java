package com.obddroid.ui.settings;

/**
 * Where the settings screen keeps secrets: {@code SecurePreferences} in the app
 * ({@link SecurePreferencesSecretStore}), a map in tests. A secret is written and cleared here,
 * and never read back for display.
 */
public interface SecretStore {

    /** True when a non-empty secret is stored under the key. */
    boolean isSet(String key);

    /** Returns whether the secret was saved. When it was not, the one stored before is kept. */
    boolean set(String key, String value);

    void clear(String key);

    /** False when the phone has no working key store, so secrets are only weakly protected. */
    boolean isProtectedByKeystore();
}
