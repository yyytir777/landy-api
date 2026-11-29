package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.implementation.UserContractMapper;
import com.landy.core.user.implementation.UserReader;
import com.landy.usecases.auth.application.dto.LoginCommand;

/** 검증된 공급자 정보로 로그인 계정을 확정한다. 카카오가 보증한 전화번호만 자동 인증에 사용한다. */
@Component
@RequiredArgsConstructor
public class LoginAccountPreparer {

    private final UserReader userReader;
    private final AppleCredentialReader appleCredentialReader;
    private final PhoneVerifiedUserWriter phoneVerifiedUserWriter;

    /**
     * 공급자가 보증한 신원으로 기존 계정을 찾는다. 카카오가 제공한 검증 전화번호가 있으면 계정 생성·승격까지 처리한다.
     */
    public User prepare(LoginCommand command, OAuthUserInfo identity) {
        OAuthProvider provider = UserContractMapper.toDomain(command.provider());
        if (provider == OAuthProvider.KAKAO && StringUtils.hasText(identity.phone())) {
            return phoneVerifiedUserWriter.promoteToVerified(provider, identity.email(), identity.phone());
        }
        return provider == OAuthProvider.APPLE
                ? appleCredentialReader.findActiveUserBySubject(identity.subject())
                : userReader.findByOAuth(provider, identity.email());
    }
}
