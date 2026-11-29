package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** Apple subject와 로컬 사용자 연결을 검증하고, 철회에 필요한 credential을 조회한다. */
@Component
@RequiredArgsConstructor
public class AppleCredentialReader {

    private final AppleCredentialRepository appleCredentialRepository;
    private final UserRepository userRepository;

    /**
     * Apple이 검증한 subject에 연결된 활성 자격 증명을 찾고, 연결이 없으면 null을 반환한다.
     */
    public AppleCredential findBySubject(String subject) {
        return appleCredentialRepository
                .findBySubjectAndDeletedAtIsNull(subject)
                .orElse(null);
    }

    /**
     * 사용자의 활성 Apple 자격 증명을 조회한다. 저장된 연결이 없으면 null을 반환한다.
     */
    private AppleCredential findByUserId(Long userId) {
        return appleCredentialRepository.findByUserIdAndDeletedAtIsNull(userId).orElse(null);
    }

    /**
     * 본인 탈퇴에 필요한 Apple 자격 증명을 확보하고, 없으면 철회 실패로 중단한다.
     */
    public AppleCredential requireForRevocation(Long userId) {
        AppleCredential credential = findByUserId(userId);
        if (credential == null) throw BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        return credential;
    }

    /**
     * Apple subject에 연결된 활성 계정만 로그인 대상으로 반환한다. 연결이 깨졌거나 공급자가 다르면 인증 실패로 처리한다.
     */
    public User findActiveUserBySubject(String subject) {
        AppleCredential credential = findBySubject(subject);
        if (credential == null) return null;
        User user = userRepository
                .findByUserIdAndDeletedAtIsNull(credential.getUserId())
                .orElseThrow(() -> BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED));
        if (user.getProvider() != OAuthProvider.APPLE)
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        return user;
    }
}
