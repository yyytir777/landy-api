package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.infra.oauth.OAuthClient;
import com.landy.core.auth.infra.oauth.OAuthClientFactory;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.implementation.UserContractMapper;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;

/** 공급자 선택과 외부 토큰 검증을 하나의 인증 작업으로 제공한다. */
@Component
@RequiredArgsConstructor
public class OAuthAuthenticator {

    private final OAuthClientFactory oAuthClientFactory;

    /**
     * 로그인 command의 공급자와 토큰만 외부 검증 경로에 전달해 검증된 신원 정보를 반환한다.
     */
    public OAuthUserInfo authenticate(LoginCommand command) {
        OAuthProvider provider = UserContractMapper.toDomain(command.provider());
        return authenticate(provider, command.token());
    }

    /**
     * 번호 인증 시작 요청에서 공급자 토큰을 다시 검증한다. 사용자가 입력한 전화번호는 공급자 검증 신원에 섞지 않는다.
     */
    public OAuthUserInfo authenticate(PhoneVerificationCommand command) {
        OAuthProvider provider = UserContractMapper.toDomain(command.provider());
        return authenticate(provider, command.token());
    }

    /**
     * 공급자에 맞는 클라이언트를 선택하고 토큰으로 사용자 정보를 검증·조회한다.
     */
    private OAuthUserInfo authenticate(OAuthProvider provider, String token) {
        OAuthClient client = oAuthClientFactory.getClient(provider);
        return client.fetchUserInfo(token);
    }
}
