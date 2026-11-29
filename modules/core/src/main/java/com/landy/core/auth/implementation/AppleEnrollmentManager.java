package com.landy.core.auth.implementation;

import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.user.domain.entity.User;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** Apple 자격 증명을 보관하고, 사용자 상태를 확인해 최초 가입과 DRAFT 가입 재개를 처리한다. */
@Component
@RequiredArgsConstructor
public class AppleEnrollmentManager {

    private final AppleCredentialReader appleCredentialReader;
    private final AppleTokenManager appleTokenManager;
    private final AppleDraftWriter appleDraftWriter;

    /**
     * 기존 Apple 가입 초안은 재개하고, 처음 가입하면 authorization code를 교환해 자격 증명과 초안을 저장한다. 저장 실패 시 새 토큰 철회를 시도하고 전화번호 충돌은 업무 오류로 바꾼다.
     */
    public User prepareDraft(String subject, String email, String phone, String authorizationCode) {
        AppleCredential existing = appleCredentialReader.findBySubject(subject);
        if (existing != null) {
            return appleDraftWriter.resumeDraft(existing, phone);
        }
        if (!StringUtils.hasText(authorizationCode)) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }

        appleDraftWriter.requirePhoneNotRegistered(phone);
        String refreshToken = appleTokenManager.exchange(authorizationCode);
        String encryptedRefreshToken = appleTokenManager.encrypt(refreshToken);
        try {
            return appleDraftWriter.createDraft(subject, email, phone, encryptedRefreshToken);
        } catch (RuntimeException e) {
            appleTokenManager.revokeBestEffort(refreshToken);
            throw mapPhoneConflict(e);
        }
    }

    /**
     * 전화번호 유니크 제약 충돌만 사용자에게 의미 있는 중복 번호 오류로 바꾸고 다른 저장 실패는 유지한다.
     */
    private RuntimeException mapPhoneConflict(RuntimeException exception) {
        if (!(exception instanceof DataIntegrityViolationException)) return exception;
        for (Throwable current = exception; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("users_phone_unique"))
                return BusinessException.of(ErrorCode.PHONE_ALREADY_REGISTERED);
        }
        return exception;
    }
}
