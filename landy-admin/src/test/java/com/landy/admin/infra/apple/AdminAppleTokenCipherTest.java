package com.landy.admin.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

/** 사용자 API가 저장한 v1 AES-GCM 형식을 복호화하고 형식·키 오류를 거절하는지 확인한다. 사용자 API 암호문과의 대조는 coreContractTest가 맡는다. */
class AdminAppleTokenCipherTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final String BASE64_KEY = Base64.getEncoder().encodeToString(KEY);

    @Test
    void decryptsVersionedGcmCiphertext() throws Exception {
        byte[] iv = "fixed-iv-12b".getBytes(StandardCharsets.US_ASCII);
        String encrypted = "v1:" + base64(iv) + ":" + base64(encrypt(iv, "apple-refresh-token"));

        assertThat(new AdminAppleTokenCipher(BASE64_KEY).decrypt(encrypted)).isEqualTo("apple-refresh-token");
    }

    @Test
    void rejectsUnknownFormatTamperedCiphertextAndWrongKey() throws Exception {
        AdminAppleTokenCipher cipher = new AdminAppleTokenCipher(BASE64_KEY);
        byte[] iv = "fixed-iv-12b".getBytes(StandardCharsets.US_ASCII);
        byte[] ciphertext = encrypt(iv, "apple-refresh-token");
        ciphertext[0] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher.decrypt("v2:a:b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher.decrypt("v1:" + base64(new byte[8]) + ":" + base64(ciphertext)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher.decrypt("v1:" + base64(iv) + ":" + base64(ciphertext)))
                .isInstanceOf(IllegalArgumentException.class);
        String otherKey = Base64.getEncoder().encodeToString(new byte[32]);
        String valid = "v1:" + base64(iv) + ":" + base64(encrypt(iv, "apple-refresh-token"));
        assertThatThrownBy(() -> new AdminAppleTokenCipher(otherKey).decrypt(valid))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void encryptionKeyMustBeThirtyTwoBytesOfBase64() {
        assertThatThrownBy(() -> new AdminAppleTokenCipher(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid Apple token encryption key");
        assertThatThrownBy(() -> new AdminAppleTokenCipher("not base64!"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid Apple token encryption key");
    }

    private static byte[] encrypt(byte[] iv, String plaintext) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY, "AES"), new GCMParameterSpec(128, iv));
        return cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
