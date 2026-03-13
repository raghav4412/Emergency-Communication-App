package com.example.project;

import android.util.Base64;
import android.util.Log;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * AES-128 CBC encryption for all P2P socket messages.
 *
 * Both peers derive the same 128-bit key from a shared passphrase using SHA-256,
 * so no key-exchange round-trip is needed over the raw socket connection.
 * A unique IV is derived per message and prepended to the ciphertext.
 *
 * Wire format:  Base64( IV[16 bytes] + AES-CBC-ciphertext )
 */
public class MessageCrypto {

    private static final String TAG        = WiFiDirectActivity.TAG;
    private static final String PASSPHRASE = "MeshGuard_P2P_Key_2025";
    private static final String ALGORITHM  = "AES/CBC/PKCS5Padding";
    private static final int    IV_LEN     = 16;

    private final SecretKeySpec secretKey;

    public MessageCrypto() {
        secretKey = deriveKey(PASSPHRASE);
    }

    /**
     * Encrypts plaintext and returns a Base64-encoded (IV + ciphertext) string.
     * Falls back to returning the original plaintext on any error so the app
     * never crashes due to a crypto failure.
     */
    public String encrypt(String plaintext) {
        try {
            byte[] iv      = makeIv(plaintext + System.nanoTime());
            Cipher cipher  = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new IvParameterSpec(iv));
            byte[] enc     = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[IV_LEN + enc.length];
            System.arraycopy(iv,  0, combined, 0,      IV_LEN);
            System.arraycopy(enc, 0, combined, IV_LEN, enc.length);
            return Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "Encryption failed: " + e.getMessage());
            return plaintext;
        }
    }

    /**
     * Decrypts a Base64-encoded (IV + ciphertext) string back to plaintext.
     * Returns the raw input on failure.
     */
    public String decrypt(String ciphertext) {
        try {
            byte[] combined  = Base64.decode(ciphertext, Base64.NO_WRAP);
            byte[] iv        = Arrays.copyOfRange(combined, 0,      IV_LEN);
            byte[] enc       = Arrays.copyOfRange(combined, IV_LEN, combined.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(iv));
            return new String(cipher.doFinal(enc), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "Decryption failed: " + e.getMessage());
            return ciphertext;
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static SecretKeySpec deriveKey(String passphrase) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(passphrase.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(Arrays.copyOf(hash, 16), "AES");
        } catch (Exception e) {
            throw new RuntimeException("Key derivation failed", e);
        }
    }

    private static byte[] makeIv(String seed) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(seed.getBytes(StandardCharsets.UTF_8));
            return Arrays.copyOf(hash, IV_LEN);
        } catch (Exception e) {
            return new byte[IV_LEN];
        }
    }
}