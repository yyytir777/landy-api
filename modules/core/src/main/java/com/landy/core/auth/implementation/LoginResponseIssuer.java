package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserContractMapper;
import com.landy.usecases.auth.application.dto.AuthResult;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.user.application.type.ExternalUserStatus;

/** 가입 단계별 로그인 결과와 허용할 토큰 종류를 결정한다. 관리자 발급 정책에는 관여하지 않는다. */
@Component
@RequiredArgsConstructor
public class LoginResponseIssuer {

    private final LoginTokenIssuer loginTokenIssuer;

    /**
     * 미가입·가입 초안에는 전화번호 입력 필요 결과를, 인증된 계정에는 세션을 포함한 성공 결과를 반환한다.
     */
    public LoginResponse login(User user) {
        if (user == null) {
            return LoginResponse.of(AuthResult.PHONE_REQUIRED, null, null, null, null);
        }
        if (user.getUserStatus() == UserStatus.DRAFT) {
            ExternalUserStatus status = UserContractMapper.toContract(user.getUserStatus());
            return LoginResponse.of(AuthResult.PHONE_REQUIRED, user.getUserId(), null, null, status);
        }
        return success(user);
    }

    /**
     * 인증번호 확인을 이어갈 수 있도록 access token만 포함한 응답을 만든다.
     */
    public LoginResponse verificationRequired(User user) {
        String accessToken = loginTokenIssuer.issueAccessToken(user.getUserId());
        ExternalUserStatus status = UserContractMapper.toContract(user.getUserStatus());
        return LoginResponse.of(AuthResult.PHONE_VERIFY_REQUIRED, user.getUserId(), accessToken, null, status);
    }

    /**
     * 정상 로그인 세션을 발급·저장한 뒤 사용자 상태와 두 토큰을 성공 응답에 담는다.
     */
    public LoginResponse success(User user) {
        TokenPair issuedTokens = loginTokenIssuer.issue(user.getUserId());
        ExternalUserStatus status = UserContractMapper.toContract(user.getUserStatus());
        return LoginResponse.of(
                AuthResult.SUCCESS, user.getUserId(), issuedTokens.accessToken(), issuedTokens.refreshToken(), status);
    }
}
