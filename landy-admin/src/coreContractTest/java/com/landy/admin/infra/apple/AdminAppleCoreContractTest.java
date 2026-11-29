package com.landy.admin.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.landy.core.auth.infra.apple.AppleTokenCipher;

/**
 * 관리자 대행 탈퇴의 Apple 철회가 사용자 API의 저장 형식과 맞는지 core와 대조한다.
 *
 * <p>사용자 API가 가입 때 암호화해 둔 refresh 토큰을 관리자가 같은 키로 복호화해야 한다. Apple 요청의 client secret 형식은
 * 관리자 Apple HTTP 어댑터 테스트에서 실제 요청 본문으로 검증한다.
 */
class AdminAppleCoreContractTest {

    private static final String ENCRYPTION_KEY = "q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vEjRWeJq80=";

    @Test
    void refreshTokenEncryptedByTheUserApiIsDecryptedByAdmin() {
        String encrypted = new AppleTokenCipher(ENCRYPTION_KEY).encrypt("apple-refresh-token");

        assertThat(new AdminAppleTokenCipher(ENCRYPTION_KEY).decrypt(encrypted)).isEqualTo("apple-refresh-token");
    }
}
