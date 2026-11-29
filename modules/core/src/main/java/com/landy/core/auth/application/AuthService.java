package com.landy.core.auth.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.implementation.AuthDeviceSessionCleaner;
import com.landy.core.auth.implementation.JwtTokenCodec;
import com.landy.core.auth.implementation.LoginAccountPreparer;
import com.landy.core.auth.implementation.LoginResponseIssuer;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.implementation.OAuthAuthenticator;
import com.landy.core.auth.implementation.PhoneVerificationDraftPreparer;
import com.landy.core.auth.implementation.PhoneVerificationManager;
import com.landy.core.auth.implementation.RefreshTokenStore;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.UserReader;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.RefreshCommand;
import com.landy.usecases.auth.application.dto.TokenPair;

/** 로그인·요청 인증·세션 수명주기의 업무 단계를 조립한다. 외부 인증과 세션 정리는 자체 작업의 트랜잭션을 따른다. */
@Service
@RequiredArgsConstructor
public class AuthService implements AuthUseCase {

    private final OAuthAuthenticator oAuthAuthenticator;
    private final RefreshTokenStore refreshTokenStore;
    private final AuthDeviceSessionCleaner authDeviceSessionCleaner;
    private final JwtTokenCodec jwtTokenCodec;
    private final LoginTokenIssuer loginTokenIssuer;
    private final LoginAccountPreparer loginAccountPreparer;
    private final LoginResponseIssuer loginResponseIssuer;
    private final PhoneVerificationDraftPreparer phoneVerificationDraftPreparer;
    private final PhoneVerificationManager phoneVerificationManager;
    private final UserReader userReader;

    @Override
    public LoginResponse login(LoginCommand command) {
        OAuthUserInfo verifiedIdentity = oAuthAuthenticator.authenticate(command);
        User loginUser = loginAccountPreparer.prepare(command, verifiedIdentity);
        return loginResponseIssuer.login(loginUser);
    }

    @Override
    public LoginResponse sendPhoneVerification(PhoneVerificationCommand command) {
        OAuthUserInfo verifiedIdentity = oAuthAuthenticator.authenticate(command);
        User draftUser = phoneVerificationDraftPreparer.prepare(command, verifiedIdentity);
        phoneVerificationManager.sendVerificationCode(draftUser);
        return loginResponseIssuer.verificationRequired(draftUser);
    }

    @Transactional
    @Override
    public LoginResponse confirmPhoneVerification(Long userId, ConfirmPhoneVerificationCommand command) {
        User verifiedUser = phoneVerificationManager.confirm(userId, command);
        return loginResponseIssuer.success(verifiedUser);
    }

    @Transactional
    @Override
    public void logout(Long userId) {
        refreshTokenStore.deleteAllByUserId(userId);
        authDeviceSessionCleaner.deleteAllFcmTokens(userId);
    }

    @Override
    public TokenPair refresh(RefreshCommand command) {
        return loginTokenIssuer.rotate(command);
    }

    @Override
    public Long authenticate(String accessToken, boolean allowDraft) {
        Long tokenUserId = jwtTokenCodec.parseUserId(accessToken, TokenType.ACCESS);
        userReader.requireAuthenticated(tokenUserId, allowDraft);
        return tokenUserId;
    }
}
