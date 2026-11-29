package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.implementation.UserContractMapper;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;

/** 전화번호 인증을 시작할 계정을 준비하며 Apple subject와 자격 증명 보관 정책을 적용한다. */
@Component
@RequiredArgsConstructor
public class PhoneVerificationDraftPreparer {

    private final PhoneVerifiedUserWriter phoneVerifiedUserWriter;
    private final AppleEnrollmentManager appleEnrollmentManager;
    private final PhoneVerificationManager phoneVerificationManager;

    /**
     * 검증된 공급자 신원과 사용자가 입력한 번호로 인증 초안을 준비한다. Apple 가입은 자격 증명 저장·재개 작업 후 초안 상태를 확인한다.
     */
    public User prepare(PhoneVerificationCommand command, OAuthUserInfo identity) {
        OAuthProvider provider = UserContractMapper.toDomain(command.provider());
        if (provider == OAuthProvider.APPLE) {
            User draft = appleEnrollmentManager.prepareDraft(
                    identity.subject(), identity.email(), command.phone(), command.authorizationCode());
            phoneVerificationManager.requireDraft(draft);
            return draft;
        }
        return phoneVerifiedUserWriter.provisionDraft(provider, identity.email(), command.phone());
    }
}
