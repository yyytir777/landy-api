package com.landy.core.user.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleCredentialRemover;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;

/**
 * 외부 자격 증명 철회 이후 사용자 잠금과 모든 로컬 lifecycle 삭제를 하나의 트랜잭션으로 수행한다.
 * 여러 도메인의 삭제와 credential 제거를 원자적으로 저장하는 작업이라 Writer로 둔다.
 * 외부 철회는 호출자({@link AccountDeletionManager}, 관리자 대행 삭제)가 이 트랜잭션 밖에서 먼저 수행한다.
 */
@Component
@RequiredArgsConstructor
public class UserDeletionWriter {

    private final UserReader userReader;
    private final AppleCredentialReader appleCredentialReader;
    private final AppleCredentialRemover appleCredentialRemover;
    private final AccountDeletionCoordinator accountDeletionCoordinator;

    /**
     * 계정과 하위 도메인 데이터를 하나의 쓰기 트랜잭션에서 정리한다.
     */
    @Transactional
    public void deleteMe(Long userId) {
        deleteLocalData(userId, null);
    }

    /** 선택 의견과 하위 context 정리·계정 삭제를 같은 쓰기 트랜잭션에서 확정한다. */
    @Transactional
    public void deleteMe(Long userId, UserWithdrawalFeedback feedback) {
        deleteLocalData(userId, feedback);
    }

    /**
     * Apple 자격 증명을 확보한 뒤 로컬 데이터 정리와 자격 증명 물리 삭제를 함께 커밋한다.
     */
    @Transactional
    public void deleteAppleUser(Long userId) {
        AppleCredential credential = appleCredentialReader.requireForRevocation(userId);
        deleteLocalData(userId, null);
        appleCredentialRemover.delete(credential);
    }

    /** Apple 철회 뒤 의견·로컬 삭제·credential 제거를 함께 커밋한다. */
    @Transactional
    public void deleteAppleUser(Long userId, UserWithdrawalFeedback feedback) {
        AppleCredential credential = appleCredentialReader.requireForRevocation(userId);
        deleteLocalData(userId, feedback);
        appleCredentialRemover.delete(credential);
    }

    /**
     * 사용자를 먼저 잠그고 각 도메인의 탈퇴 정리를 호출해 토큰 발급·회전과 같은 잠금 순서를 지킨다.
     */
    private void deleteLocalData(Long userId, UserWithdrawalFeedback feedback) {
        // 발급·회전·로그아웃과 같은 user -> token 잠금 순서를 유지한다.
        User user = userReader.getActiveForUpdate(userId);
        if (feedback == null) {
            accountDeletionCoordinator.delete(user);
        } else {
            accountDeletionCoordinator.delete(user, feedback);
        }
    }
}
