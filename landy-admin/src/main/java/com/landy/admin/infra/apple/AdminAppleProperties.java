package com.landy.admin.infra.apple;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.Getter;

/**
 * 관리자 대행 탈퇴의 Apple 토큰 철회 설정이다.
 *
 * <p>사용자 API가 저장한 credential을 같은 키로 복호화하고 같은 앱 자격으로 철회해야 하므로 키를 따로 두지 않고
 * {@code oauth.apple.*}를 그대로 읽는다. 다섯 값 중 하나라도 비어 있으면 기동을 실패시킨다. 값이 비어 철회가 기동 오류 없이 조용히
 * 건너뛰어지는 것을 막는다.
 */
@Getter
@Component
public class AdminAppleProperties {

    private final String clientId;
    private final String teamId;
    private final String keyId;
    private final String privateKeyBase64;
    private final String tokenEncryptionKey;

    public AdminAppleProperties(
            @Value("${oauth.apple.client-id}") String clientId,
            @Value("${oauth.apple.team-id}") String teamId,
            @Value("${oauth.apple.key-id}") String keyId,
            @Value("${oauth.apple.private-key-base64}") String privateKeyBase64,
            @Value("${oauth.apple.token-encryption-key}") String tokenEncryptionKey) {
        this.clientId = requireText(clientId, "client id");
        this.teamId = requireText(teamId, "team id");
        this.keyId = requireText(keyId, "key id");
        this.privateKeyBase64 = requireText(privateKeyBase64, "private key");
        this.tokenEncryptionKey = requireText(tokenEncryptionKey, "token encryption key");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Apple " + name + " must not be blank");
        }
        return value;
    }
}
