package com.obddroid.ui.settings;

import java.util.HashMap;
import java.util.Map;

/** {@link SecretStore} in a map. */
final class FakeSecretStore implements SecretStore {

    final Map<String, String> secrets = new HashMap<>();

    @Override
    public boolean isSet(String key) {
        String v = secrets.get(key);
        return v != null && !v.isEmpty();
    }

    @Override
    public void set(String key, String value) {
        secrets.put(key, value);
    }

    @Override
    public void clear(String key) {
        secrets.remove(key);
    }
}
