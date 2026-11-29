package com.landy.admin.infra.googleads;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Google Ads credential 전용 암호화다. 클라이언트·광고 계정 키를 AAD로 묶어 다른 연결로의 치환을 막는다. */
@Component
public class AdminGoogleAdsCredentialCipher {
    private final String base64Key;
    private final SecureRandom random = new SecureRandom();

    public AdminGoogleAdsCredentialCipher(@Value("${google-ads.token-encryption-key:}") String base64Key) {
        this.base64Key = base64Key;
    }

    public String encrypt(String plaintext, String identity) {
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        byte[] encrypted = crypt(Cipher.ENCRYPT_MODE, plaintext.getBytes(StandardCharsets.UTF_8), iv, identity);
        return "v1:" + Base64.getEncoder().encodeToString(iv) + ":"
                + Base64.getEncoder().encodeToString(encrypted);
    }

    public String decrypt(String value, String identity) {
        try {
            String[] parts = value.split(":", -1);
            if (parts.length != 3 || !parts[0].equals("v1")) throw new IllegalArgumentException();
            byte[] iv = Base64.getDecoder().decode(parts[1]);
            if (iv.length != 12) throw new IllegalArgumentException();
            return new String(
                    crypt(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(parts[2]), iv, identity),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Google Ads credential ciphertext");
        }
    }

    private byte[] crypt(int mode, byte[] input, byte[] iv, String identity) {
        try {
            byte[] key = Base64.getDecoder().decode(base64Key);
            if (key.length != 32) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(identity.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // 공급자 토큰·암호문·설정값을 메시지나 원인에 넣지 않는다.
            throw new IllegalArgumentException("Google Ads credential encryption is unavailable");
        }
    }
}
