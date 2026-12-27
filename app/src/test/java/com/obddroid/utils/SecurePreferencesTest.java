package com.obddroid.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.ProviderException;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * SecurePreferences format, migration and plaintext clean-up (obd-mrx). The Android Keystore is not
 * available on the JVM, so the Keystore cipher runs with an ordinary AES key: same AES/GCM code path.
 */
public class SecurePreferencesTest {

    private static final String PACKAGE = "com.obddroid";

    /** java.util.Base64 in place of android.util.Base64; the MIME decoder accepts wrapped legacy values. */
    private static final SecurePreferences.Codec CODEC = new SecurePreferences.Codec() {
        @Override
        public String encode(byte[] data) {
            return Base64.getEncoder().encodeToString(data);
        }

        @Override
        public byte[] decode(String text) {
            return Base64.getMimeDecoder().decode(text);
        }
    };

    private FakePrefs secure;
    private FakePrefs defaults;
    private SecurePreferences.ByteCipher keystore;
    private SecurePreferences.ByteCipher legacy;

    @Before
    public void setUp() throws Exception {
        secure = new FakePrefs();
        defaults = new FakePrefs();
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        keystore = new SecurePreferences.KeystoreCipher(key);
        legacy = new SecurePreferences.LegacyCipher(PACKAGE);
    }

    private SecurePreferences open() {
        return new SecurePreferences(secure, defaults, keystore, legacy, CODEC);
    }

    /** A value exactly as the pre-Keystore code wrote it: AES/ECB, android Base64.DEFAULT (wrapped). */
    private static String legacyValue(String plain) throws GeneralSecurityException {
        byte[] encrypted = new SecurePreferences.LegacyCipher(PACKAGE).encrypt(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.getMimeEncoder(76, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(encrypted) + "\n";
    }

    @Test
    public void newValuesUseKeystoreFormatAndRoundTrip() {
        SecurePreferences prefs = open();
        prefs.setOpenAiApiKey("sk-test-123");
        prefs.setRemoteTelemetryPassword("hunter2");

        String stored = secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, "");
        assertTrue(stored, stored.startsWith(SecurePreferences.KEYSTORE_PREFIX));
        assertFalse(stored.contains("sk-test"));
        assertEquals("sk-test-123", prefs.getOpenAiApiKey());
        assertEquals("hunter2", prefs.getRemoteTelemetryPassword());
        assertTrue(prefs.hasOpenAiApiKey());
    }

    @Test
    public void sameValueEncryptsDifferentlyEachTime() {
        SecurePreferences prefs = open();
        prefs.setOpenAiApiKey("sk-same");
        String first = secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, "");
        prefs.setOpenAiApiKey("sk-same");
        assertNotEquals("GCM must use a fresh IV", first, secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, ""));
    }

    @Test
    public void legacyValuesAreMigratedToKeystore() throws Exception {
        secure.data.put(SecurePreferences.KEY_OPENAI_API_KEY, legacyValue("sk-legacy-key"));
        secure.data.put(SecurePreferences.KEY_REMOTE_TELEMETRY_PASSWORD, legacyValue("old-pass"));

        SecurePreferences prefs = open();

        for (String key : SecurePreferences.SECRET_KEYS) {
            String stored = secure.getString(key, "");
            assertTrue(key + ": " + stored, stored.startsWith(SecurePreferences.KEYSTORE_PREFIX));
        }
        assertEquals("sk-legacy-key", prefs.getOpenAiApiKey());
        assertEquals("old-pass", prefs.getRemoteTelemetryPassword());

        // Idempotent: a second instance leaves the migrated values untouched.
        String migrated = secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, "");
        assertEquals("sk-legacy-key", open().getOpenAiApiKey());
        assertEquals(migrated, secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, ""));
    }

    @Test
    public void withoutKeystoreLegacyFormatStaysReadableAndWritable() throws Exception {
        secure.data.put(SecurePreferences.KEY_OPENAI_API_KEY, legacyValue("sk-api22"));
        SecurePreferences prefs = new SecurePreferences(secure, defaults, null, legacy, CODEC);

        assertEquals("sk-api22", prefs.getOpenAiApiKey());
        prefs.setRemoteTelemetryPassword("p");
        assertFalse(secure.getString(SecurePreferences.KEY_REMOTE_TELEMETRY_PASSWORD, "")
            .startsWith(SecurePreferences.KEYSTORE_PREFIX));
        assertEquals("p", prefs.getRemoteTelemetryPassword());
    }

    @Test
    public void plaintextCopiesInDefaultPrefsAreMovedAndDeleted() {
        defaults.data.put("openai_api_key", " sk-plain ");
        defaults.data.put("remote_telemetry_password", "");
        defaults.data.put("unrelated", "kept");

        SecurePreferences prefs = open();

        assertEquals("sk-plain", prefs.getOpenAiApiKey());
        assertFalse(defaults.contains("openai_api_key"));
        assertFalse(defaults.contains("remote_telemetry_password"));
        assertEquals("kept", defaults.getString("unrelated", null));
    }

    @Test
    public void plaintextCopyDoesNotOverwriteSecureValue() {
        open().setOpenAiApiKey("sk-current");
        defaults.data.put("openai_api_key", "sk-stale");

        assertEquals("sk-current", open().getOpenAiApiKey());
        assertFalse(defaults.contains("openai_api_key"));
    }

    @Test
    public void undecryptableValueReadsAsEmpty() throws Exception {
        open().setOpenAiApiKey("sk-elsewhere");
        // A new Keystore key, as after a restore on another device.
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        keystore = new SecurePreferences.KeystoreCipher(generator.generateKey());

        SecurePreferences prefs = open();
        assertEquals("", prefs.getOpenAiApiKey());
        assertFalse(prefs.hasOpenAiApiKey());
    }

    /** A Keystore that opens but fails on use, as some devices' do (obd-99vu). */
    private static final SecurePreferences.ByteCipher THROWING = new SecurePreferences.ByteCipher() {
        @Override
        public byte[] encrypt(byte[] plain) {
            throw new ProviderException("invented key store failure");
        }

        @Override
        public byte[] decrypt(byte[] encrypted) {
            throw new ProviderException("invented key store failure");
        }
    };

    @Test
    public void aFailedSaveIsReportedAndKeepsTheOldValues() {
        SecurePreferences.ByteCipher working = keystore;
        assertTrue(open().setOpenAiApiKey("sk-old"));
        assertTrue(open().setRemoteTelemetryPassword("old-pass"));

        keystore = THROWING;
        assertFalse(open().setOpenAiApiKey("sk-new"));
        assertFalse(open().setRemoteTelemetryPassword("new-pass"));

        keystore = working;
        assertEquals("sk-old", open().getOpenAiApiKey());
        assertEquals("old-pass", open().getRemoteTelemetryPassword());
    }

    @Test
    public void aValueThatDoesNotReadBackIsNotSaved() {
        assertTrue(open().setOpenAiApiKey("sk-old"));
        String before = secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, "");

        SecurePreferences.ByteCipher working = keystore;
        keystore = new SecurePreferences.ByteCipher() {
            @Override
            public byte[] encrypt(byte[] plain) throws GeneralSecurityException {
                return working.encrypt(plain);
            }

            @Override
            public byte[] decrypt(byte[] encrypted) {
                throw new ProviderException("invented key store failure");
            }
        };
        assertFalse(open().setOpenAiApiKey("sk-new"));
        assertEquals(before, secure.getString(SecurePreferences.KEY_OPENAI_API_KEY, ""));
    }

    @Test
    public void aSaveThatDoesNotReachTheDiskIsReported() {
        secure.commitResult = false;
        assertFalse(open().setOpenAiApiKey("sk"));
    }

    @Test
    public void aPlainCopyStaysUntilItCouldBeMoved() {
        SecurePreferences.ByteCipher working = keystore;
        defaults.data.put("openai_api_key", "sk-plain");

        keystore = THROWING;
        assertEquals("", open().getOpenAiApiKey());
        assertEquals("sk-plain", defaults.getString("openai_api_key", null));

        keystore = working;
        assertEquals("sk-plain", open().getOpenAiApiKey());
        assertFalse(defaults.contains("openai_api_key"));
    }

    @Test
    public void readingWithAThrowingKeystoreGivesNoValueAndNoCrash() {
        open().setOpenAiApiKey("sk-old");
        open().setRemoteTelemetryPassword("old-pass");

        keystore = THROWING;
        SecurePreferences prefs = open();
        assertEquals("", prefs.getOpenAiApiKey());
        assertFalse(prefs.hasOpenAiApiKey());
        assertEquals("", prefs.getRemoteTelemetryPassword());
    }

    @Test
    public void tellsWhetherTheKeystoreProtectsTheSecrets() {
        assertTrue(open().isProtectedByKeystore());
        keystore = null;
        assertFalse(open().isProtectedByKeystore());
    }

    @Test
    public void clearRemovesValues() {
        SecurePreferences prefs = open();
        prefs.setOpenAiApiKey("sk");
        prefs.setRemoteTelemetryPassword("pw");
        prefs.clearOpenAiApiKey();
        prefs.clearRemoteTelemetryPassword();
        assertTrue(secure.data.isEmpty());
    }

    @Test
    public void keystoreCipherRejectsTamperedCiphertext() throws Exception {
        byte[] encrypted = keystore.encrypt("abc".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("abc".getBytes(StandardCharsets.UTF_8), keystore.decrypt(encrypted));
        encrypted[encrypted.length - 1] ^= 1;
        try {
            keystore.decrypt(encrypted);
            throw new AssertionError("tampered ciphertext decrypted");
        } catch (GeneralSecurityException expected) {
            // GCM tag check failed, as it should.
        }
    }

    /** In-memory SharedPreferences; edits apply on apply() and commit(). */
    private static final class FakePrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();
        boolean commitResult = true;

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }
        @SuppressWarnings("unchecked")
        @Override public Set<String> getStringSet(String key, Set<String> defValues) {
            Object v = data.get(key);
            return v instanceof Set ? (Set<String>) v : defValues;
        }
        @Override public int getInt(String key, int defValue) { return defValue; }
        @Override public long getLong(String key, long defValue) { return defValue; }
        @Override public float getFloat(String key, float defValue) { return defValue; }
        @Override public boolean getBoolean(String key, boolean defValue) { return defValue; }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public Editor edit() { return new FakeEditor(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }

        private final class FakeEditor implements Editor {
            private final Map<String, Object> puts = new HashMap<>();
            private final Set<String> removes = new HashSet<>();
            private boolean clear;

            @Override public Editor putString(String key, String value) { puts.put(key, value); return this; }
            @Override public Editor putStringSet(String key, Set<String> values) { puts.put(key, values); return this; }
            @Override public Editor putInt(String key, int value) { puts.put(key, value); return this; }
            @Override public Editor putLong(String key, long value) { puts.put(key, value); return this; }
            @Override public Editor putFloat(String key, float value) { puts.put(key, value); return this; }
            @Override public Editor putBoolean(String key, boolean value) { puts.put(key, value); return this; }
            @Override public Editor remove(String key) { removes.add(key); return this; }
            @Override public Editor clear() { clear = true; return this; }
            @Override public boolean commit() {
                if (clear) data.clear();
                for (String key : removes) data.remove(key);
                data.putAll(puts);
                return commitResult;
            }
            @Override public void apply() { commit(); }
        }
    }
}
