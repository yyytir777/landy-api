package com.landy.core.auth.infra.apple;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class AppleTokenCipher {

    private static final String VERSION = "v1";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom secureRandom;

    public AppleTokenCipher(String base64Key) {
        this(base64Key, new SecureRandom());
    }

    AppleTokenCipher(String base64Key, SecureRandom secureRandom) {
        byte[] decodedKey = decodeKey(base64Key);
        this.key = new SecretKeySpec(decodedKey, "AES");
        this.secureRandom = secureRandom;
    }

    public String encrypt(String plaintext) {
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plaintextBytes = plaintext.getBytes(StandardCharsets.UTF_8);
            byte[] encrypted = cipher.doFinal(plaintextBytes);
            return VERSION + ":" + encode(iv) + ":" + encode(encrypted);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Apple token encryption failed", e);
        }
    }

    public String decrypt(String encryptedValue) {
        String[] parts = encryptedValue == null ? new String[0] : encryptedValue.split(":", -1);
        if (parts.length != 3 || !VERSION.equals(parts[0])) {
            throw new IllegalArgumentException("Unsupported Apple token ciphertext format");
        }
        try {
            byte[] iv = Base64.getDecoder().decode(parts[1]);
            if (iv.length != IV_BYTES) {
                throw new IllegalArgumentException("Invalid Apple token ciphertext");
            }
            byte[] encrypted = Base64.getDecoder().decode(parts[2]);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plaintext = cipher.doFinal(encrypted);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Apple token ciphertext", e);
        }
    }

    private static byte[] decodeKey(String base64Key) {
        try {
            byte[] decoded = Base64.getDecoder().decode(base64Key);
            if (decoded.length != KEY_BYTES) {
                throw new IllegalArgumentException("Apple token encryption key must be 32 bytes");
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Apple token encryption key", e);
        }
    }

    private static String encode(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
