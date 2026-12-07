package io.oz.album;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import io.oz.albumtier.ISecret;

/**
 * Seals users' passwords saved in preferences, with an AES key generated in, and never
 * leaving, the Android Keystore: reading the preferences doesn't reveal the passwords.
 *
 * <p>Sealed text: base64(iv):base64(cipher), AES/GCM/NoPadding.</p>
 *
 * <p>The key is lost when the app is restored on another device; then {@link #open(String)}
 * returns null, and the user enters the password again.</p>
 *
 * @since 0.7.6
 */
public class KeystoreSecret implements ISecret {
    static final String keystore = "AndroidKeyStore";
    static final String alias = "album-pswd";
    static final String transform = "AES/GCM/NoPadding";
    static final int tagbits = 128;

    SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(keystore);
        ks.load(null);
        if (ks.containsAlias(alias))
            return ((KeyStore.SecretKeyEntry) ks.getEntry(alias, null)).getSecretKey();

        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keystore);
        g.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    @Override
    public String seal(String plain) {
        if (plain == null) return null;
        try {
            Cipher c = Cipher.getInstance(transform);
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":"
                 + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e("KeystoreSecret", "Sealing failed: " + e.getMessage());
            return null;
        }
    }

    @Override
    public String open(String sealed) {
        if (sealed == null) return null;
        try {
            int i = sealed.indexOf(':');
            if (i <= 0) return null;
            byte[] iv = Base64.decode(sealed.substring(0, i), Base64.NO_WRAP);
            byte[] ct = Base64.decode(sealed.substring(i + 1), Base64.NO_WRAP);

            Cipher c = Cipher.getInstance(transform);
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(tagbits, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e("KeystoreSecret", "Opening failed: " + e.getMessage());
            return null;
        }
    }
}
