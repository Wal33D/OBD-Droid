package com.obddroid.ui.settings;

import com.obddroid.utils.SecurePreferences;

/** {@link SecretStore} over {@link SecurePreferences}: the two secrets it knows. */
public final class SecurePreferencesSecretStore implements SecretStore {

    private final SecurePreferences secure;

    public SecurePreferencesSecretStore(SecurePreferences secure) {
        this.secure = secure;
    }

    @Override
    public boolean isSet(String key) {
        String value;
        if (SettingKeys.OPENAI_API_KEY.equals(key)) {
            value = secure.getOpenAiApiKey();
        } else if (SettingKeys.REMOTE_PASSWORD.equals(key)) {
            value = secure.getRemoteTelemetryPassword();
        } else {
            throw unknown(key);
        }
        return value != null && !value.isEmpty();
    }

    @Override
    public boolean set(String key, String value) {
        if (SettingKeys.OPENAI_API_KEY.equals(key)) {
            return secure.setOpenAiApiKey(value);
        } else if (SettingKeys.REMOTE_PASSWORD.equals(key)) {
            return secure.setRemoteTelemetryPassword(value);
        } else {
            throw unknown(key);
        }
    }

    @Override
    public void clear(String key) {
        if (SettingKeys.OPENAI_API_KEY.equals(key)) {
            secure.clearOpenAiApiKey();
        } else if (SettingKeys.REMOTE_PASSWORD.equals(key)) {
            secure.clearRemoteTelemetryPassword();
        } else {
            throw unknown(key);
        }
    }

    @Override
    public boolean isProtectedByKeystore() {
        return secure.isProtectedByKeystore();
    }

    private static IllegalArgumentException unknown(String key) {
        return new IllegalArgumentException("not a secret setting: " + key);
    }
}
