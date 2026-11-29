package com.landy.core.user.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.ActiveUserChecker;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 활성 사용자 조회와 잠금 순서를 소유한다. 인증 진입점과 업무 서비스가 동일한 삭제 필터를 사용한다. */
@Component
@RequiredArgsConstructor
public class UserReader implements ActiveUserChecker {

    private final UserRepository userRepository;

    /**
     * 삭제되지 않은 사용자를 요구한다. ID 누락이나 대상 부재는 동일한 사용자 없음 오류로 처리한다.
     */
    public User getActive(Long userId) {
        if (userId == null) throw BusinessException.of(ErrorCode.USER_NOT_FOUND);
        return userRepository
                .findByUserIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));
    }

    /** 사용자 타입을 노출하지 않고 다른 업무의 활성 계정 확인을 수행한다. */
    @Override
    public void requireActiveUser(Long userId) {
        getActive(userId);
    }

    /**
     * 활성 사용자 행을 잠가 계정 쓰기와 세션 정리 작업의 공통 잠금 출발점으로 사용한다.
     */
    public User getActiveForUpdate(Long userId) {
        if (userId == null) throw BusinessException.of(ErrorCode.USER_NOT_FOUND);
        return userRepository
                .findActiveByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));
    }

    /**
     * 검증된 공급자와 이메일에 연결된 활성 사용자를 찾고 미가입이면 null을 반환한다.
     */
    public User findByOAuth(OAuthProvider provider, String email) {
        return userRepository
                .findByProviderAndEmailAndDeletedAtIsNull(provider, email)
                .orElse(null);
    }

    /**
     * 요청 토큰의 사용자가 현재 활성 상태인지 확인하고, 허용된 경로에서만 미인증 가입 초안을 통과시킨다.
     */
    public void requireAuthenticated(Long userId, boolean allowDraft) {
        User user = getActive(userId);
        if (!user.isPhoneVerified() && !allowDraft) throw BusinessException.of(ErrorCode.PHONE_VERIFICATION_REQUIRED);
    }
}
