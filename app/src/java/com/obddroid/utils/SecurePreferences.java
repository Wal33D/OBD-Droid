package com.obddroid.utils;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Stores secrets (the user's OpenAI API key, the remote telemetry password).
 *
 * <p>Values are encrypted with AES-256-GCM under a key that lives in the Android Keystore and
 * never leaves it. Stored values carry the prefix {@value #KEYSTORE_PREFIX}.
 *
 * <p>Earlier versions encrypted with AES/ECB under a key derived from the package name, which any
 * copy of the APK can recompute. Those values are migrated to the Keystore format the first time
 * the class is used, and plaintext copies the settings screen used to leave in the default
 * preferences are moved in and deleted.
 *
 * <p>Where a device has no working Keystore, the legacy format stays in use;
 * {@link #isProtectedByKeystore()} says so. A Keystore that opens but then fails never costs a
 * stored value: a secret is written only after it was encrypted and read back.
 * The prefs file is excluded from backup and device transfer (res/xml/backup_rules.xml and
 * res/xml/data_extraction_rules.xml): a Keystore ciphertext cannot be decrypted on another device.
 */
public class SecurePreferences
{
    private static final Logger log = Logger.getLogger(SecurePreferences.class.getName());

    /** Prefs file name; the backup rules exclude {@code PREFS_NAME + ".xml"}. */
    public static final String PREFS_NAME = "obddroid_secure_prefs";
    static final String KEY_OPENAI_API_KEY = "openai_api_key";
    static final String KEY_REMOTE_TELEMETRY_PASSWORD = "remote_telemetry_password";
    static final String[] SECRET_KEYS = {KEY_OPENAI_API_KEY, KEY_REMOTE_TELEMETRY_PASSWORD};

    static final String KEYSTORE_PREFIX = "ks1:";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS = "obddroid_secure_prefs_aes";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    /** Serialises Keystore key creation and migration across instances and threads. */
    private static final Object LOCK = new Object();

    /** Encrypts and decrypts raw bytes; implementations must be thread-safe. */
    interface ByteCipher
    {
        byte[] encrypt(byte[] plain) throws GeneralSecurityException;

        byte[] decrypt(byte[] encrypted) throws GeneralSecurityException;
    }

    /** Base64 used for stored values; android.util.Base64 is a stub in JVM unit tests. */
    interface Codec
    {
        String encode(byte[] data);

        byte[] decode(String text);
    }

    private final SharedPreferences preferences;
    @Nullable private final ByteCipher keystoreCipher;
    private final ByteCipher legacyCipher;
    private final Codec codec;

    public SecurePreferences(Context context)
    {
        this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
             PreferenceManager.getDefaultSharedPreferences(context),
             createKeystoreCipher(),
             new LegacyCipher(context.getPackageName()),
             ANDROID_CODEC);
    }

    @VisibleForTesting
    SecurePreferences(SharedPreferences preferences,
                      @Nullable SharedPreferences defaultPreferences,
                      @Nullable ByteCipher keystoreCipher,
                      ByteCipher legacyCipher,
                      Codec codec)
    {
        this.preferences = preferences;
        this.keystoreCipher = keystoreCipher;
        this.legacyCipher = legacyCipher;
        this.codec = codec;
        synchronized (LOCK)
        {
            migrate(defaultPreferences);
        }
    }

    /**
     * Re-encrypts legacy values under the Keystore key, and moves plaintext copies out of the
     * default preferences. Idempotent: a second run finds nothing to do.
     */
    private void migrate(@Nullable SharedPreferences defaultPreferences)
    {
        SharedPreferences.Editor editor = preferences.edit();
        boolean changed = false;
        for (String key : SECRET_KEYS)
        {
            String stored = preferences.getString(key, "");
            if (keystoreCipher != null && !stored.isEmpty() && !stored.startsWith(KEYSTORE_PREFIX))
            {
                String plain = decryptLegacy(stored);
                if (!plain.isEmpty())
                {
                    String reEncrypted = encryptChecked(plain);
                    if (reEncrypted != null)
                    {
                        editor.putString(key, reEncrypted);
                        changed = true;
                    }
                }
            }
        }
        if (changed)
        {
            editor.apply();
        }

        if (defaultPreferences == null)
        {
            return;
        }
        SharedPreferences.Editor defaults = defaultPreferences.edit();
        boolean defaultsChanged = false;
        for (String key : SECRET_KEYS)
        {
            if (!defaultPreferences.contains(key))
            {
                continue;
            }
            Object value = defaultPreferences.getAll().get(key);
            String plain = value instanceof String ? ((String) value).trim() : "";
            if (!plain.isEmpty() && get(key).isEmpty()
                && !(put(key, plain) && plain.equals(get(key))))
            {
                // The only copy: it stays until a later start can move it.
                log.warning("Plain copy of " + key + " kept, it could not be stored encrypted");
                continue;
            }
            defaults.remove(key);
            defaultsChanged = true;
        }
        if (defaultsChanged)
        {
            defaults.apply();
        }
    }

    private String encrypt(String value)
    {
        if (value == null || value.isEmpty())
        {
            return "";
        }
        byte[] plain = value.getBytes(StandardCharsets.UTF_8);
        try
        {
            if (keystoreCipher != null)
            {
                return KEYSTORE_PREFIX + codec.encode(keystoreCipher.encrypt(plain));
            }
            return codec.encode(legacyCipher.encrypt(plain));
        }
        catch (GeneralSecurityException | RuntimeException e)
        {
            log.log(Level.SEVERE, "Failed to encrypt value", e);
            return "";
        }
    }

    /**
     * The value to store, or null when it cannot be encrypted or does not read back as it was.
     */
    @Nullable
    private String encryptChecked(String value)
    {
        String encrypted = encrypt(value);
        return !encrypted.isEmpty() && value.equals(decrypt(encrypted)) ? encrypted : null;
    }

    private String decrypt(String stored)
    {
        if (stored == null || stored.isEmpty())
        {
            return "";
        }
        if (!stored.startsWith(KEYSTORE_PREFIX))
        {
            return decryptLegacy(stored);
        }
        if (keystoreCipher == null)
        {
            log.warning("Keystore value present but the Keystore is unavailable");
            return "";
        }
        try
        {
            byte[] encrypted = codec.decode(stored.substring(KEYSTORE_PREFIX.length()));
            return new String(keystoreCipher.decrypt(encrypted), StandardCharsets.UTF_8);
        }
        catch (GeneralSecurityException | RuntimeException e)
        {
            // Key gone (app data cleared, restored on another device): the user re-enters it.
            // A failing Keystore may also throw ProviderException, a RuntimeException.
            log.log(Level.SEVERE, "Failed to decrypt value", e);
            return "";
        }
    }

    private String decryptLegacy(String stored)
    {
        try
        {
            return new String(legacyCipher.decrypt(codec.decode(stored)), StandardCharsets.UTF_8);
        }
        catch (GeneralSecurityException | IllegalArgumentException e)
        {
            log.log(Level.SEVERE, "Failed to decrypt legacy value", e);
            return "";
        }
    }

    /** Returns whether the value was saved. When it was not, the old value is left as it is. */
    private boolean put(String key, String value)
    {
        String stored = value == null || value.isEmpty() ? "" : encryptChecked(value);
        return stored != null && preferences.edit().putString(key, stored).commit();
    }

    private String get(String key)
    {
        return decrypt(preferences.getString(key, ""));
    }

    /**
     * False on a device without a working Keystore: secrets are then stored in the legacy format,
     * whose key any copy of the APK can recompute.
     */
    public boolean isProtectedByKeystore()
    {
        return keystoreCipher != null;
    }

    /**
     * Stores the OpenAI API key securely.
     *
     * @return false when it could not be saved; the key stored before is then still there
     */
    public boolean setOpenAiApiKey(String apiKey)
    {
        return put(KEY_OPENAI_API_KEY, apiKey);
    }

    /**
     * Retrieves the OpenAI API key.
     */
    public String getOpenAiApiKey()
    {
        return get(KEY_OPENAI_API_KEY);
    }

    /**
     * Checks if an OpenAI API key is configured.
     */
    public boolean hasOpenAiApiKey()
    {
        String key = getOpenAiApiKey();
        return key != null && !key.trim().isEmpty();
    }

    /**
     * Clears the stored OpenAI API key.
     */
    public void clearOpenAiApiKey()
    {
        preferences.edit().remove(KEY_OPENAI_API_KEY).apply();
    }

    /**
     * Stores the Remote Telemetry password securely.
     *
     * @return false when it could not be saved; the password stored before is then still there
     */
    public boolean setRemoteTelemetryPassword(String password)
    {
        return put(KEY_REMOTE_TELEMETRY_PASSWORD, password);
    }

    /**
     * Retrieves the Remote Telemetry password.
     */
    public String getRemoteTelemetryPassword()
    {
        return get(KEY_REMOTE_TELEMETRY_PASSWORD);
    }

    /**
     * Clears the stored Remote Telemetry password.
     */
    public void clearRemoteTelemetryPassword()
    {
        preferences.edit()
            .remove(KEY_REMOTE_TELEMETRY_PASSWORD)
            .apply();
    }

    // ---------------------------------------------------------------- ciphers

    private static final Codec ANDROID_CODEC = new Codec()
    {
        @Override
        public String encode(byte[] data)
        {
            return Base64.encodeToString(data, Base64.NO_WRAP);
        }

        @Override
        public byte[] decode(String text)
        {
            // DEFAULT decoding also accepts the line-wrapped legacy values.
            return Base64.decode(text, Base64.DEFAULT);
        }
    };

    /** Returns the Keystore cipher, or null where the device's Keystore does not work. */
    @Nullable
    private static ByteCipher createKeystoreCipher()
    {
        try
        {
            synchronized (LOCK)
            {
                return new KeystoreCipher(loadOrCreateKey());
            }
        }
        catch (GeneralSecurityException | IOException | RuntimeException e)
        {
            // Some devices ship a broken Keystore; keep working with the legacy format there.
            log.log(Level.SEVERE, "Android Keystore unavailable, using legacy encryption", e);
            return null;
        }
    }

    private static SecretKey loadOrCreateKey() throws GeneralSecurityException, IOException
    {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER);
        keyStore.load(null);
        KeyStore.Entry entry = keyStore.getEntry(KEYSTORE_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry)
        {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return generator.generateKey();
    }

    /** AES-GCM; output is the 12-byte IV followed by ciphertext and tag. */
    static final class KeystoreCipher implements ByteCipher
    {
        private static final String TRANSFORMATION = "AES/GCM/NoPadding";
        private final SecretKey key;

        KeystoreCipher(SecretKey key)
        {
            this.key = key;
        }

        @Override
        public byte[] encrypt(byte[] plain) throws GeneralSecurityException
        {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            // The Keystore generates the IV (caller-provided IVs are refused by default).
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != GCM_IV_BYTES)
            {
                throw new GeneralSecurityException("Unexpected GCM IV");
            }
            byte[] body = cipher.doFinal(plain);
            byte[] out = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(body, 0, out, iv.length, body.length);
            return out;
        }

        @Override
        public byte[] decrypt(byte[] encrypted) throws GeneralSecurityException
        {
            if (encrypted.length <= GCM_IV_BYTES)
            {
                throw new GeneralSecurityException("Ciphertext too short");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, encrypted, 0, GCM_IV_BYTES));
            return cipher.doFinal(encrypted, GCM_IV_BYTES, encrypted.length - GCM_IV_BYTES);
        }
    }

    /**
     * The pre-Keystore scheme: AES/ECB under SHA-256(packageName + "_obddroid_2024")[0..16].
     * Kept to read old values for migration, and to store where the Keystore is broken.
     */
    @SuppressLint("GetInstance") // stored values are in ECB; naming another mode here would lose them
    static final class LegacyCipher implements ByteCipher
    {
        private static final String TRANSFORMATION = "AES";
        private final SecretKey key;

        LegacyCipher(String packageName)
        {
            this.key = deriveKey(packageName);
        }

        private static SecretKey deriveKey(String packageName)
        {
            try
            {
                byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((packageName + "_obddroid_2024").getBytes(StandardCharsets.UTF_8));
                byte[] keyBytes = new byte[16];
                System.arraycopy(hash, 0, keyBytes, 0, 16);
                return new SecretKeySpec(keyBytes, "AES");
            }
            catch (GeneralSecurityException e)
            {
                // SHA-256 is mandatory on every Android release.
                throw new IllegalStateException(e);
            }
        }

        @Override
        public byte[] encrypt(byte[] plain) throws GeneralSecurityException
        {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            return cipher.doFinal(plain);
        }

        @Override
        public byte[] decrypt(byte[] encrypted) throws GeneralSecurityException
        {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key);
            return cipher.doFinal(encrypted);
        }
    }
}
