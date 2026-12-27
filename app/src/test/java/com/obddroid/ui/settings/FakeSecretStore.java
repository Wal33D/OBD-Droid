package com.obddroid.ui.settings;

import java.util.HashMap;
import java.util.Map;

/** {@link SecretStore} in a map. */
final class FakeSecretStore implements SecretStore {

    final Map<String, String> secrets = new HashMap<>();
    /** False: every save fails and leaves what was stored. */
    boolean saves = true;
    /** False: a phone without a working key store. */
    boolean keystore = true;

    @Override
    public boolean isSet(String key) {
        String v = secrets.get(key);
        return v != null && !v.isEmpty();
    }

    @Override
    public boolean set(String key, String value) {
        if (saves) {
            secrets.put(key, value);
        }
        return saves;
    }

    @Override
    public void clear(String key) {
        secrets.remove(key);
    }

    @Override
    public boolean isProtectedByKeystore() {
        return keystore;
    }
}
