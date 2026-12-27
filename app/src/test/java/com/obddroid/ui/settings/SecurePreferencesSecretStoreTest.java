package com.obddroid.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.utils.SecurePreferences;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** The store passes on what {@link SecurePreferences} says about a save and about the key store (obd-dcxk). */
public class SecurePreferencesSecretStoreTest {

    /** A context with preferences in memory; the test JVM has no Android key store. */
    private static final class MemoryContext extends ContextWrapper {
        private final Map<String, MemoryPreferences> files = new HashMap<>();

        MemoryContext() {
            super(null);
        }

        @Override
        public String getPackageName() {
            return "com.example.invented";
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return files.computeIfAbsent(name, n -> new MemoryPreferences());
        }
    }

    /** Answers as told, and notes which secret was written. */
    private static final class ScriptedPreferences extends SecurePreferences {
        boolean saves;
        boolean keystore;
        String written = "";

        ScriptedPreferences() {
            super(new MemoryContext());
        }

        @Override
        public boolean setOpenAiApiKey(String apiKey) {
            written = "key";
            return saves;
        }

        @Override
        public boolean setRemoteTelemetryPassword(String password) {
            written = "password";
            return saves;
        }

        @Override
        public boolean isProtectedByKeystore() {
            return keystore;
        }
    }

    private final ScriptedPreferences secure = new ScriptedPreferences();
    private final SecretStore store = new SecurePreferencesSecretStore(secure);

    @Test
    public void aSaveReportsWhetherItWorked() {
        for (boolean saves : new boolean[] {true, false}) {
            secure.saves = saves;
            assertEquals(saves, store.set("openai_api_key", "invented"));
            assertEquals("key", secure.written);
            assertEquals(saves, store.set("remote_telemetry_password", "invented"));
            assertEquals("password", secure.written);
        }
    }

    @Test
    public void theKeyStoreStateIsPassedOn() {
        secure.keystore = true;
        assertTrue(store.isProtectedByKeystore());
        secure.keystore = false;
        assertFalse(store.isProtectedByKeystore());
    }
}
