package com.landy.admin.infra.apple;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 사용자 API가 가입 때 암호화해 둔 Apple refresh 토큰을 복호화한다. 관리자는 철회만 하므로 암호화는 두지 않는다.
 *
 * <p>저장 형식이 데이터 계약이다: {@code "v1:" + base64(IV 12바이트) + ":" + base64(암호문)}, AES/GCM/NoPadding, 태그 128비트,
 * 키는 {@code oauth.apple.token-encryption-key}를 base64 디코드한 32바이트다. 키가 형식에 맞지 않으면 기동을 실패시킨다.
 */
@Component
public class AdminAppleTokenCipher {

    private static final String VERSION = "v1";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;

    @Autowired
    public AdminAppleTokenCipher(AdminAppleProperties properties) {
        this(properties.getTokenEncryptionKey());
    }

    AdminAppleTokenCipher(String base64Key) {
        this.key = new SecretKeySpec(decodeKey(base64Key), "AES");
    }

    /** 형식이 다르거나 키·태그가 맞지 않으면 {@link IllegalArgumentException}을 던진다. */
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
}
