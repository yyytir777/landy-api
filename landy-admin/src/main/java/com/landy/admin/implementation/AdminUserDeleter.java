package com.landy.admin.implementation;

import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.domain.entity.AdminAppleCredential;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.infra.apple.AdminAppleTokenCipher;
import com.landy.admin.infra.apple.AdminAppleTokenRevoker;
import com.landy.admin.infra.persistence.AdminAppleCredentialRepository;

/**
 * 관리자 대행 삭제다. 본인 탈퇴와 같은 범위로 계정과 소유 데이터를 삭제하되, Apple 토큰 철회는 best-effort로 시도한다.
 * 철회 실패나 credential 누락이 운영자의 계정 정리를 막으면 안 된다.
 * 트랜잭션 밖에서 호출해야 한다. 철회(외부 I/O) 후 {@link AdminUserDeletionWriter}가 자체 트랜잭션을 연다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminUserDeleter {

    private final AdminUserReader users;
    private final AdminAppleCredentialRepository appleCredentials;
    private final AdminAppleTokenCipher appleTokenCipher;
    private final AdminAppleTokenRevoker appleTokenRevoker;
    private final AdminUserDeletionWriter userDeletionWriter;

    /** 비Apple 계정과 credential이 없는 Apple 계정은 철회 없이 로컬 삭제만 수행한다. */
    public void delete(Long userId) {
        AdminUserAccount user = users.requireActive(userId);
        if (user.getProvider() != AdminOAuthProvider.APPLE) {
            userDeletionWriter.delete(userId);
            return;
        }

        Optional<AdminAppleCredential> appleCredential = appleCredentials.findByUserIdAndDeletedAtIsNull(userId);
        if (appleCredential.isEmpty()) {
            log.warn("admin 삭제: Apple credential 없음 — 철회 없이 로컬 삭제만 수행. userId={}", userId);
            userDeletionWriter.delete(userId);
            return;
        }
        try {
            String refreshToken = appleTokenCipher.decrypt(appleCredential.get().getEncryptedRefreshToken());
            appleTokenRevoker.revoke(refreshToken);
        } catch (RuntimeException exception) {
            log.warn("admin 삭제: Apple 토큰 철회 실패 — 로컬 삭제는 진행. userId={}", userId, exception);
        }
        userDeletionWriter.deleteAppleUser(userId);
    }
}
