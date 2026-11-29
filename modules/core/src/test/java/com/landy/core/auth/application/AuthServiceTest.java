package com.landy.core.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleEnrollmentManager;
import com.landy.core.auth.implementation.AuthDeviceSessionCleaner;
import com.landy.core.auth.implementation.LoginAccountPreparer;
import com.landy.core.auth.implementation.LoginResponseIssuer;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.implementation.PhoneVerificationDraftPreparer;
import com.landy.core.auth.implementation.PhoneVerificationManager;
import com.landy.core.auth.implementation.PhoneVerifiedUserWriter;
import com.landy.core.auth.implementation.RefreshTokenStore;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.core.auth.infra.oauth.OAuthClient;
import com.landy.core.auth.infra.oauth.OAuthClientFactory;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.AuthResult;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;
import com.landy.usecases.user.application.type.ExternalUserStatus;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private OAuthClientFactory oAuthClientFactory;

    @Mock
    private RefreshTokenStore refreshTokenStore;

    @Mock
    private AuthDeviceSessionCleaner deviceSessionCleaner;

    @Mock
    private UserRepository userRepository;

    @Mock
    private JwtUtils jwtUtils;

    @Mock
    private OAuthClient oAuthClient;

    @Mock
    private LoginTokenIssuer loginTokenIssuer;

    @Mock
    private PhoneVerifiedUserWriter userWriter;

    @Mock
    private AppleEnrollmentManager appleEnrollment;

    @Mock
    private AppleCredentialReader appleCredentials;

    @Mock
    private PhoneVerificationManager verification;

    private AuthService authService;

    @org.junit.jupiter.api.BeforeEach
    void wireSteps() {
        authService = new AuthService(
                new com.landy.core.auth.implementation.OAuthAuthenticator(oAuthClientFactory),
                refreshTokenStore,
                deviceSessionCleaner,
                new com.landy.core.auth.implementation.JwtTokenCodec(jwtUtils),
                loginTokenIssuer,
                new LoginAccountPreparer(
                        new com.landy.core.user.implementation.UserReader(userRepository),
                        appleCredentials,
                        userWriter),
                new LoginResponseIssuer(loginTokenIssuer),
                new PhoneVerificationDraftPreparer(userWriter, appleEnrollment, verification),
                verification,
                new com.landy.core.user.implementation.UserReader(userRepository));
    }

    @AfterEach
    void clearLogContext() {
        // 실제 HTTP 요청은 RequestLoggingFilter가 finally에서 비운다. 직접 호출하는 단위 테스트만 명시적으로 정리한다.
        MDC.clear();
    }

    private User verifiedUser(Long id) {
        return UserFixture.builder().userId(id).userStatus(UserStatus.VERIFIED).build();
    }

    private User draftUser(Long id) {
        return UserFixture.builder().userId(id).userStatus(UserStatus.DRAFT).build();
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"VERIFIED", "ONBOARDED"})
    @DisplayName("전화번호 인증을 마친 OAuth 유저가 로그인하면 SUCCESS와 두 토큰, 계약 상태를 반환한다")
    void login_phoneVerifiedUser_returnsSuccessWithTokens(UserStatus status) {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.GOOGLE, "id-token");
        User user = UserFixture.builder().userId(1L).userStatus(status).build();
        when(oAuthClientFactory.getClient(OAuthProvider.GOOGLE)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("id-token")).thenReturn(new OAuthUserInfo("user@example.com", null));
        when(userRepository.findByProviderAndEmailAndDeletedAtIsNull(OAuthProvider.GOOGLE, "user@example.com"))
                .thenReturn(Optional.of(user));
        when(loginTokenIssuer.issue(1L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse res = authService.login(req);

        assertThat(res.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(res.userId()).isEqualTo(1L);
        assertThat(res.accessToken()).isEqualTo("access");
        assertThat(res.refreshToken()).isEqualTo("refresh");
        assertThat(res.userStatus()).isEqualTo(ExternalUserStatus.valueOf(status.name()));
        verify(loginTokenIssuer).issue(1L);
    }

    @Test
    @DisplayName("DRAFT OAuth 유저로 로그인하면 토큰 없이 PHONE_REQUIRED를 반환한다")
    void login_existingDraft_returnsPhoneRequiredWithoutTokens() {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.KAKAO, "kakao-id-token");
        when(oAuthClientFactory.getClient(OAuthProvider.KAKAO)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("kakao-id-token")).thenReturn(new OAuthUserInfo("kakao@example.com", null));
        when(userRepository.findByProviderAndEmailAndDeletedAtIsNull(OAuthProvider.KAKAO, "kakao@example.com"))
                .thenReturn(Optional.of(draftUser(2L)));

        LoginResponse response = authService.login(req);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_REQUIRED);
        assertThat(response.userId()).isEqualTo(2L);
        assertThat(response.accessToken()).isNull();
        assertThat(response.refreshToken()).isNull();
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.DRAFT);
    }

    @Test
    @DisplayName("처음 보는 OAuth 계정이면 유저를 만들지 않고 PHONE_REQUIRED를 반환한다")
    void login_newOauth_returnsPhoneRequiredWithoutTokens() {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.KAKAO, "kakao-id-token");
        when(oAuthClientFactory.getClient(OAuthProvider.KAKAO)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("kakao-id-token")).thenReturn(new OAuthUserInfo("kakao@example.com", null));
        when(userRepository.findByProviderAndEmailAndDeletedAtIsNull(OAuthProvider.KAKAO, "kakao@example.com"))
                .thenReturn(Optional.empty());

        LoginResponse response = authService.login(req);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_REQUIRED);
        assertThat(response.userId()).isNull();
        assertThat(response.accessToken()).isNull();
        assertThat(response.refreshToken()).isNull();
        assertThat(response.userStatus()).isNull();
    }

    @Test
    @DisplayName("기존 Apple 사용자는 email이 아니라 subject로 조회해 로그인한다")
    void login_existingAppleUser_resolvesBySubject() {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.APPLE, "identity-token");
        User user = verifiedUser(7L);
        when(oAuthClientFactory.getClient(OAuthProvider.APPLE)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("identity-token"))
                .thenReturn(new OAuthUserInfo("relay@example.com", null, "apple-subject"));
        when(appleCredentials.findActiveUserBySubject("apple-subject")).thenReturn(user);
        when(loginTokenIssuer.issue(7L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse response = authService.login(req);

        assertThat(response.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(response.userId()).isEqualTo(7L);
        verify(userRepository, never()).findByProviderAndEmailAndDeletedAtIsNull(any(), any());
    }

    @Test
    @DisplayName("처음 보는 Apple subject는 유저를 만들지 않고 PHONE_REQUIRED를 반환한다")
    void login_newAppleSubject_returnsPhoneRequired() {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.APPLE, "identity-token");
        when(oAuthClientFactory.getClient(OAuthProvider.APPLE)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("identity-token"))
                .thenReturn(new OAuthUserInfo("relay@example.com", null, "new-subject"));
        when(appleCredentials.findActiveUserBySubject("new-subject")).thenReturn(null);

        LoginResponse response = authService.login(req);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_REQUIRED);
        assertThat(response.userId()).isNull();
    }

    @Test
    @DisplayName("KAKAO가 아닌 OAuth 정보의 전화번호는 자동 인증에 사용하지 않는다")
    void login_nonKakaoPhone_doesNotDelegateAutomaticPhoneVerification() {
        LoginCommand req = new LoginCommand(ExternalOAuthProvider.GOOGLE, "google-id-token");
        when(oAuthClientFactory.getClient(OAuthProvider.GOOGLE)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("google-id-token"))
                .thenReturn(new OAuthUserInfo("google@example.com", "010-1234-5678"));
        when(userRepository.findByProviderAndEmailAndDeletedAtIsNull(OAuthProvider.GOOGLE, "google@example.com"))
                .thenReturn(Optional.empty());

        LoginResponse response = authService.login(req);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_REQUIRED);
        assertThat(response.userId()).isNull();
        verify(userWriter, never()).promoteToVerified(any(), any(), any());
    }

    @Test
    @DisplayName("전화번호 인증번호 발송 시 provider 토큰을 다시 검증해 email과 phone을 인증 서비스로 넘긴다")
    void sendPhoneVerification_verifiesProviderToken() {
        PhoneVerificationCommand req =
                new PhoneVerificationCommand(ExternalOAuthProvider.KAKAO, "kakao-token", "010-1234-5678", null);
        LoginResponse issued =
                new LoginResponse(AuthResult.PHONE_VERIFY_REQUIRED, 1L, "access", null, ExternalUserStatus.DRAFT);
        when(oAuthClientFactory.getClient(OAuthProvider.KAKAO)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("kakao-token"))
                .thenReturn(new OAuthUserInfo("kakao@example.com", "010-9999-8888"));
        User draft = draftUser(1L);
        when(userWriter.provisionDraft(OAuthProvider.KAKAO, "kakao@example.com", "010-1234-5678"))
                .thenReturn(draft);
        when(loginTokenIssuer.issueAccessToken(1L)).thenReturn("access");

        LoginResponse response = authService.sendPhoneVerification(req);

        assertThat(response).isEqualTo(issued);
        verify(userWriter).provisionDraft(OAuthProvider.KAKAO, "kakao@example.com", "010-1234-5678");
        verify(verification).sendVerificationCode(draft);
    }

    @Test
    @DisplayName("Apple 전화번호 인증은 subject credential을 준비한 뒤 기존 SMS 발송 흐름을 사용한다")
    void sendPhoneVerification_applePreparesCredentialAndReusesSmsFlow() {
        PhoneVerificationCommand req = new PhoneVerificationCommand(
                ExternalOAuthProvider.APPLE, "identity-token", "010-1234-5678", "authorization-code");
        User draft = draftUser(8L);
        LoginResponse issued =
                new LoginResponse(AuthResult.PHONE_VERIFY_REQUIRED, 8L, "access", null, ExternalUserStatus.DRAFT);
        OAuthUserInfo info = new OAuthUserInfo("relay@example.com", null, "apple-subject");
        when(oAuthClientFactory.getClient(OAuthProvider.APPLE)).thenReturn(oAuthClient);
        when(oAuthClient.fetchUserInfo("identity-token")).thenReturn(info);
        when(appleEnrollment.prepareDraft("apple-subject", "relay@example.com", "010-1234-5678", "authorization-code"))
                .thenReturn(draft);
        when(loginTokenIssuer.issueAccessToken(8L)).thenReturn("access");

        LoginResponse response = authService.sendPhoneVerification(req);

        assertThat(response).isEqualTo(issued);
        verify(verification).requireDraft(draft);
        verify(verification).sendVerificationCode(draft);
        verify(userWriter, never()).provisionDraft(any(), any(), any());
    }

    @Test
    @DisplayName("로그아웃하면 userId 기준 refresh 토큰과 fcm 토큰을 모두 삭제한다")
    void logout_deletesTokensByUserId() {
        authService.logout(1L);

        verify(refreshTokenStore).deleteAllByUserId(1L);
        verify(deviceSessionCleaner).deleteAllFcmTokens(1L);
    }

    @Test
    void authenticationValidatesTokenBeforeLookingUpCurrentUser() {
        BusinessException invalidToken = BusinessException.of(ErrorCode.ACCESS_TOKEN_INVALID);
        when(jwtUtils.parseUserId("invalid-access", TokenType.ACCESS)).thenThrow(invalidToken);

        assertThatThrownBy(() -> authService.authenticate("invalid-access", false))
                .isSameAs(invalidToken);
        org.mockito.Mockito.verifyNoInteractions(userRepository);
    }

    @Test
    void validTokenForDeletedUserCannotAuthenticate() {
        when(jwtUtils.parseUserId("deleted-user-access", TokenType.ACCESS)).thenReturn(7L);
        when(userRepository.findByUserIdAndDeletedAtIsNull(7L)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> authService.authenticate("deleted-user-access", false))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"VERIFIED", "ONBOARDED"})
    void phoneVerifiedUserIsReadOnceAfterAccessTokenValidation(UserStatus status) {
        when(jwtUtils.parseUserId("verified-access", TokenType.ACCESS)).thenReturn(7L);
        when(userRepository.findByUserIdAndDeletedAtIsNull(7L))
                .thenReturn(Optional.of(
                        UserFixture.builder().userId(7L).userStatus(status).build()));

        assertThat(authService.authenticate("verified-access", false)).isEqualTo(7L);
        org.mockito.InOrder authenticationSteps = org.mockito.Mockito.inOrder(jwtUtils, userRepository);
        authenticationSteps.verify(jwtUtils).parseUserId("verified-access", TokenType.ACCESS);
        authenticationSteps.verify(userRepository).findByUserIdAndDeletedAtIsNull(7L);
        authenticationSteps.verifyNoMoreInteractions();
    }

    @Test
    void draftUserCannotAuthenticateForVerifiedOnlyRoute() {
        when(jwtUtils.parseUserId("draft-access", TokenType.ACCESS)).thenReturn(7L);
        when(userRepository.findByUserIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(draftUser(7L)));
        assertThatThrownBy(() -> authService.authenticate("draft-access", false))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PHONE_VERIFICATION_REQUIRED);
    }

    @Test
    void draftUserCanAuthenticateForPhoneVerificationRoute() {
        when(jwtUtils.parseUserId("draft-access", TokenType.ACCESS)).thenReturn(7L);
        when(userRepository.findByUserIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(draftUser(7L)));
        assertThat(authService.authenticate("draft-access", true)).isEqualTo(7L);
    }
}
