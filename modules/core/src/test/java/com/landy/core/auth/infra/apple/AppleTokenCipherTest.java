package com.landy.core.auth.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AppleTokenCipherTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    @DisplayName("Apple refresh token을 버전이 포함된 AES-GCM 문자열로 암복호화한다")
    void encryptAndDecryptRoundTrip() {
        AppleTokenCipher cipher = new AppleTokenCipher(KEY, new SecureRandom());

        String encrypted = cipher.encrypt("apple-refresh-token");

        assertThat(encrypted).startsWith("v1:");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("apple-refresh-token");
    }

    @Test
    @DisplayName("같은 refresh token도 매번 다른 IV로 암호화한다")
    void encryptUsesRandomIv() {
        AppleTokenCipher cipher = new AppleTokenCipher(KEY, new SecureRandom());

        String first = cipher.encrypt("same-token");
        String second = cipher.encrypt("same-token");

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    @DisplayName("암호화 키가 32바이트가 아니면 생성을 거절한다")
    void constructorRejectsInvalidKeyLength() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

        assertThatThrownBy(() -> new AppleTokenCipher(shortKey, new SecureRandom()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(shortKey);
    }

    @Test
    @DisplayName("형식이 잘못되거나 변조된 ciphertext는 복호화를 거절한다")
    void decryptRejectsMalformedOrTamperedValue() {
        AppleTokenCipher cipher = new AppleTokenCipher(KEY, new SecureRandom());
        String encrypted = cipher.encrypt("secret-token");
        String tampered = encrypted.substring(0, encrypted.length() - 2) + "AA";

        assertThatThrownBy(() -> cipher.decrypt("v2:iv:ciphertext")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher.decrypt(tampered))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret-token");
    }

    @Test
    @DisplayName("다른 키로 암호화한 값은 복호화할 수 없다")
    void decryptRejectsWrongKey() {
        AppleTokenCipher first = new AppleTokenCipher(KEY, new SecureRandom());
        byte[] otherBytes = new byte[32];
        otherBytes[0] = 1;
        AppleTokenCipher second =
                new AppleTokenCipher(Base64.getEncoder().encodeToString(otherBytes), new SecureRandom());

        assertThatThrownBy(() -> second.decrypt(first.encrypt("secret-token")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret-token");
    }
}
