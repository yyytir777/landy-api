package com.landy.core.user.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleTokenManager;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;

/**
 * 본인 탈퇴의 Apple 토큰 철회와 로컬 계정 lifecycle 삭제를 순서대로 조정한다.
 * 이 서비스는 트랜잭션 없는 컨텍스트에서 호출되는 것을 전제로 한다. Apple 철회(외부 I/O)가 호출자
 * 트랜잭션에 갇히면 revoke 확정 후 DB rollback으로 두 상태가 불일치할 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionManager {

    private final UserReader userReader;
    private final AppleCredentialReader appleCredentialReader;
    private final AppleTokenManager appleTokenManager;
    private final UserDeletionWriter userDeletionWriter;

    /**
     * Apple 계정은 토큰 철회 성공 이후에만 로컬 삭제를 수행하고, 다른 공급자는 바로 로컬 삭제 작업으로 넘긴다.
     */
    public void deleteMe(Long userId) {
        deleteMeWithFeedback(userId, null);
    }

    /** 의견 검증은 Apple 철회보다 먼저 끝내고 검증한 값만 쓰기 트랜잭션으로 전달한다. */
    public void deleteMe(Long userId, UserWithdrawalCommand command) {
        UserWithdrawalFeedback feedback = UserWithdrawalContractMapper.toFeedback(command);
        deleteMeWithFeedback(userId, feedback);
    }

    private void deleteMeWithFeedback(Long userId, UserWithdrawalFeedback feedback) {
        User user = userReader.getActive(userId);
        if (user.getProvider() != OAuthProvider.APPLE) {
            if (feedback == null) {
                userDeletionWriter.deleteMe(userId);
            } else {
                userDeletionWriter.deleteMe(userId, feedback);
            }
            return;
        }

        AppleCredential appleCredential = appleCredentialReader.requireForRevocation(userId);
        String appleRefreshToken;
        try {
            appleRefreshToken = appleTokenManager.decrypt(appleCredential.getEncryptedRefreshToken());
        } catch (RuntimeException exception) {
            log.warn("Apple refresh token 복호화 실패: userId={}", userId, exception);
            throw BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        }
        appleTokenManager.revoke(appleRefreshToken);
        if (feedback == null) {
            userDeletionWriter.deleteAppleUser(userId);
        } else {
            userDeletionWriter.deleteAppleUser(userId, feedback);
        }
    }
}
