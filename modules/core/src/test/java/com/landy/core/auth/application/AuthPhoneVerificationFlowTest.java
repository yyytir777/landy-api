package com.landy.core.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleEnrollmentManager;
import com.landy.core.auth.implementation.AuthDeviceSessionCleaner;
import com.landy.core.auth.implementation.JwtTokenCodec;
import com.landy.core.auth.implementation.LoginAccountPreparer;
import com.landy.core.auth.implementation.LoginResponseIssuer;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.implementation.OAuthAuthenticator;
import com.landy.core.auth.implementation.PhoneVerificationCodeWriter;
import com.landy.core.auth.implementation.PhoneVerificationDraftPreparer;
import com.landy.core.auth.implementation.PhoneVerifiedUserWriter;
import com.landy.core.auth.implementation.RefreshTokenStore;
import com.landy.core.auth.implementation.ReviewPhonePolicy;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.auth.infra.solapi.SolapiSmsClient;
import com.landy.core.fixture.UserFixture;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.AuthResult;
import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;
import com.landy.usecases.user.application.type.ExternalUserStatus;

@ExtendWith(MockitoExtension.class)
class AuthPhoneVerificationFlowTest {

    private static final String PHONE = "010-1234-5678";
    private static final String OTHER_PHONE = "010-9999-8888";
    private static final String REVIEW_PHONE = "010-0000-0000";
    private static final String REVIEW_CODE = "246810";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-08-07T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);

    @Mock
    private PhoneVerificationRepository phoneVerificationRepository;

    @Mock
    private PhoneVerificationCodeWriter verificationCodeWriter;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PropertyAppender propertyAppender;

    @Mock
    private LoginTokenIssuer loginTokenIssuer;

    @Mock
    private SolapiSmsClient smsClient;

    @Mock
    private OAuthAuthenticator authenticator;

    @Mock
    private AppleEnrollmentManager appleEnrollment;

    @Mock
    private AppleCredentialReader appleCredentials;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        // 사용자 쓰기의 트랜잭션 경계는 PhoneVerifiedUserWriter의 @Transactional이 소유한다.
        // 단위 테스트는 프록시 없이 실제 객체를 엮어 잠금·검증 순서를 그대로 검증한다.
        ReviewPhonePolicy reviewPhonePolicy = new ReviewPhonePolicy(REVIEW_PHONE, REVIEW_CODE);
        PhoneVerifiedUserWriter writer = new PhoneVerifiedUserWriter(
                userRepository,
                propertyAppender,
                new com.landy.core.global.infra.persistence.ConstraintViolationClassifier(),
                reviewPhonePolicy);
        com.landy.core.auth.implementation.PhoneVerificationManager verification =
                new com.landy.core.auth.implementation.PhoneVerificationManager(
                        phoneVerificationRepository,
                        verificationCodeWriter,
                        userRepository,
                        smsClient,
                        reviewPhonePolicy,
                        writer,
                        CLOCK);
        LoginResponseIssuer responses = new LoginResponseIssuer(loginTokenIssuer);
        authService = new AuthService(
                authenticator,
                org.mockito.Mockito.mock(RefreshTokenStore.class),
                org.mockito.Mockito.mock(AuthDeviceSessionCleaner.class),
                org.mockito.Mockito.mock(JwtTokenCodec.class),
                loginTokenIssuer,
                new LoginAccountPreparer(
                        new com.landy.core.user.implementation.UserReader(userRepository), appleCredentials, writer),
                responses,
                new PhoneVerificationDraftPreparer(writer, appleEnrollment, verification),
                verification,
                org.mockito.Mockito.mock(com.landy.core.user.implementation.UserReader.class));
    }

    @Test
    @DisplayName("심사용 예약 번호로 가입 인증을 시작하면 중복 검사와 SMS 없이 고정 인증번호를 저장한다")
    void startSignup_reviewPhone_storesFixedCodeWithoutSmsOrDuplicateCheck() {
        User draftUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.GOOGLE)
                .email("reviewer@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.GOOGLE, "reviewer@example.com"))
                .thenReturn(Optional.of(draftUser));
        when(loginTokenIssuer.issueAccessToken(10L)).thenReturn("access");

        LoginResponse response = send(OAuthProvider.GOOGLE, "reviewer@example.com", REVIEW_PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_VERIFY_REQUIRED);
        assertThat(draftUser.getPhone()).isEqualTo(REVIEW_PHONE);
        verify(userRepository, never()).existsByPhoneAndUserStatusNotAndDeletedAtIsNull(any(), any());
        verifyNoInteractions(smsClient);
        verify(verificationCodeWriter).replaceCode(10L, REVIEW_PHONE, REVIEW_CODE, 180000L);
    }

    @Test
    @DisplayName("신규 OAuth 가입 전화번호 인증 시작 시 DRAFT 유저를 만들고 인증번호를 발송한 뒤 DRAFT 토큰을 반환한다")
    void startSignup_newOauth_createsDraftUserAndSendsCode() {
        User savedUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenReturn(savedUser);
        when(loginTokenIssuer.issueAccessToken(10L)).thenReturn("access");

        LoginResponse response = send(OAuthProvider.KAKAO, "user1@example.com", PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_VERIFY_REQUIRED);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isNull();
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.DRAFT);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertThat(userCaptor.getValue().getProvider()).isEqualTo(OAuthProvider.KAKAO);
        assertThat(userCaptor.getValue().getEmail()).isEqualTo("user1@example.com");
        assertThat(userCaptor.getValue().getPhone()).isEqualTo(PHONE);
        assertThat(userCaptor.getValue().getUserStatus()).isEqualTo(UserStatus.DRAFT);
        assertSentCodeDelegatedFor(10L, PHONE);
        InOrder facadeOrder = inOrder(userRepository, smsClient, verificationCodeWriter, loginTokenIssuer);
        facadeOrder.verify(userRepository).save(any(User.class));
        facadeOrder.verify(smsClient).sendVerificationCode(eq(PHONE), any(String.class));
        facadeOrder.verify(verificationCodeWriter).replaceCode(eq(10L), eq(PHONE), any(String.class), eq(180000L));
        facadeOrder.verify(loginTokenIssuer).issueAccessToken(10L);
        verify(propertyAppender, never()).provisionInitialProperty(any());
    }

    @Test
    @DisplayName("같은 OAuth의 DRAFT 유저가 이미 있으면 새 유저를 만들지 않고 전화번호를 수정한 뒤 인증번호를 재발송한다")
    void startSignup_existingDraft_updatesPhoneAndSendsCode() {
        User draftUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(draftUser));
        when(loginTokenIssuer.issueAccessToken(10L)).thenReturn("access");

        LoginResponse response = send(OAuthProvider.KAKAO, "user1@example.com", OTHER_PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_VERIFY_REQUIRED);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isNull();
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.DRAFT);
        assertThat(draftUser.getPhone()).isEqualTo(OTHER_PHONE);
        verify(userRepository, never()).save(any(User.class));
        assertSentCodeDelegatedFor(10L, OTHER_PHONE);
        verify(propertyAppender, never()).provisionInitialProperty(any());
    }

    @Test
    @DisplayName("미리 준비된 Apple DRAFT도 기존 인증번호 발송과 DRAFT 토큰 발급을 사용한다")
    void sendPreparedDraftUsesExistingSmsAndTokenFlow() {
        User draft = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.APPLE)
                .email("relay@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(loginTokenIssuer.issueAccessToken(10L)).thenReturn("access");

        LoginResponse response = sendAppleDraft(draft);

        assertThat(response.result()).isEqualTo(AuthResult.PHONE_VERIFY_REQUIRED);
        assertThat(response.accessToken()).isEqualTo("access");
        assertSentCodeDelegatedFor(10L, PHONE);
    }

    @Test
    @DisplayName("다른 유저가 사용 중인 전화번호로 가입 인증을 시작하면 PHONE_ALREADY_REGISTERED를 던진다")
    void startSignup_phoneOwnedByOtherUser_throws() {
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull(PHONE, UserStatus.DRAFT))
                .thenReturn(true);

        assertThatThrownBy(() -> send(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);
        verify(userRepository, never()).save(any(User.class));
        verify(smsClient, never()).sendVerificationCode(any(), any());
        verifyNoInteractions(loginTokenIssuer);
    }

    @Test
    @DisplayName("기존 OAuth 유저가 DRAFT가 아니면 인증번호 발송을 거부한다")
    void startSignup_existingVerifiedOAuth_throwsInvalidRequest() {
        User verifiedUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(verifiedUser));

        assertThatThrownBy(() -> send(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
        verify(userRepository, never()).save(any(User.class));
        verify(smsClient, never()).sendVerificationCode(any(), any());
    }

    @Test
    @DisplayName("SMS 발송에 실패하면 인증번호를 저장하지 않는다")
    void send_whenSmsFails_doesNotStoreVerification() {
        User user = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(user));
        doThrow(BusinessException.of(ErrorCode.SMS_SEND_FAILED))
                .when(smsClient)
                .sendVerificationCode(eq(OTHER_PHONE), any(String.class));

        assertThatThrownBy(() -> send(OAuthProvider.KAKAO, "user1@example.com", OTHER_PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.SMS_SEND_FAILED);

        verifyNoInteractions(verificationCodeWriter, loginTokenIssuer);
    }

    @Test
    @DisplayName("문자 발송 후 인증코드 교체가 실패하면 오류를 전달하고 DRAFT 토큰을 발급하지 않는다")
    void send_whenCodeReplacementFails_doesNotIssueToken() {
        User draft = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.APPLE)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        DataIntegrityViolationException exception = new DataIntegrityViolationException("code replacement failed");
        doThrow(exception).when(verificationCodeWriter).replaceCode(eq(10L), eq(PHONE), any(String.class), anyLong());

        assertThatThrownBy(() -> sendAppleDraft(draft)).isSameAs(exception);

        InOrder order = inOrder(smsClient, verificationCodeWriter);
        order.verify(smsClient).sendVerificationCode(eq(PHONE), any(String.class));
        order.verify(verificationCodeWriter).replaceCode(eq(10L), eq(PHONE), any(String.class), eq(180000L));
        verifyNoInteractions(loginTokenIssuer);
    }

    @Test
    @DisplayName("검증된 전화번호로 처음 로그인하면 VERIFIED 유저와 최초 건물을 만들고 로그인 토큰을 반환한다")
    void loginWithVerifiedPhone_newOauth_createsVerifiedUserAndInitialProperty() {
        User savedUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenReturn(savedUser);
        when(loginTokenIssuer.issue(10L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse response = loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isEqualTo("refresh");
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.VERIFIED);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertThat(userCaptor.getValue().getProvider()).isEqualTo(OAuthProvider.KAKAO);
        assertThat(userCaptor.getValue().getEmail()).isEqualTo("user1@example.com");
        assertThat(userCaptor.getValue().getPhone()).isEqualTo(PHONE);
        assertThat(userCaptor.getValue().getUserStatus()).isEqualTo(UserStatus.VERIFIED);
        verify(userRepository).flush();
        verify(propertyAppender).provisionInitialProperty(10L);
        verify(loginTokenIssuer).issue(10L);
        verify(smsClient, never()).sendVerificationCode(any(), any());
    }

    @Test
    @DisplayName("검증된 전화번호로 기존 DRAFT가 로그인하면 전화번호를 갱신하고 VERIFIED로 승격한다")
    void loginWithVerifiedPhone_existingDraft_updatesAndVerifiesUser() {
        User draftUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(OTHER_PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(draftUser));
        when(loginTokenIssuer.issue(10L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse response = loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.VERIFIED);
        assertThat(draftUser.getPhone()).isEqualTo(PHONE);
        assertThat(draftUser.getUserStatus()).isEqualTo(UserStatus.VERIFIED);
        verify(userRepository, never()).save(any(User.class));
        verify(userRepository).flush();
        verify(propertyAppender).provisionInitialProperty(10L);
        verify(loginTokenIssuer).issue(10L);
    }

    @Test
    @DisplayName("이미 인증된 OAuth 유저는 Kakao 전화번호를 무시하고 기존 계정으로 재로그인한다")
    void loginWithVerifiedPhone_existingVerified_returnsExistingUser() {
        User verifiedUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(OTHER_PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(verifiedUser));
        when(loginTokenIssuer.issue(10L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse response = loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE);

        assertThat(response.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.VERIFIED);
        assertThat(verifiedUser.getPhone()).isEqualTo(OTHER_PHONE);
        verify(userRepository, never()).existsByPhoneAndUserStatusNotAndDeletedAtIsNull(PHONE, UserStatus.DRAFT);
        verify(userRepository, never()).save(any(User.class));
        verify(userRepository, never()).flush();
        verify(propertyAppender, never()).provisionInitialProperty(any());
        verify(loginTokenIssuer).issue(10L);
    }

    @Test
    @DisplayName("검증된 전화번호가 다른 가입 유저의 것이면 기존 DRAFT도 변경하지 않고 PHONE_ALREADY_REGISTERED를 던진다")
    void loginWithVerifiedPhone_phoneOwnedByOtherUser_throwsWithoutChangingDraft() {
        User draftUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(OTHER_PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(draftUser));
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull(PHONE, UserStatus.DRAFT))
                .thenReturn(true);

        assertThatThrownBy(() -> loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);

        assertThat(draftUser.getPhone()).isEqualTo(OTHER_PHONE);
        assertThat(draftUser.getUserStatus()).isEqualTo(UserStatus.DRAFT);
        verify(userRepository, never()).save(any(User.class));
        verify(userRepository, never()).flush();
        verify(propertyAppender, never()).provisionInitialProperty(any());
        verify(loginTokenIssuer, never()).issue(any());
    }

    @Test
    @DisplayName("신규 VERIFIED 저장 중 전화번호 unique 충돌도 PHONE_ALREADY_REGISTERED로 변환한다")
    void loginWithVerifiedPhone_phoneUniqueConstraintOnSave_throwsAlreadyRegistered() {
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenThrow(new DataIntegrityViolationException("users_phone_unique"));

        assertThatThrownBy(() -> loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);

        verify(userRepository, never()).flush();
        verify(propertyAppender, never()).provisionInitialProperty(any());
        verify(loginTokenIssuer, never()).issue(any());
    }

    @Test
    @DisplayName("신규 VERIFIED 저장 중 전화번호 외 무결성 오류는 PHONE_ALREADY_REGISTERED로 오인하지 않는다")
    void loginWithVerifiedPhone_otherConstraintOnSave_rethrowsOriginalException() {
        DataIntegrityViolationException exception = new DataIntegrityViolationException("users_provider_email_unique");
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenThrow(exception);

        assertThatThrownBy(() -> loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isSameAs(exception);

        verify(propertyAppender, never()).provisionInitialProperty(any());
        verify(loginTokenIssuer, never()).issue(any());
    }

    @Test
    @DisplayName("기존 DRAFT 승격 중 전화번호 unique 충돌도 PHONE_ALREADY_REGISTERED로 변환한다")
    void loginWithVerifiedPhone_phoneUniqueConstraintOnFlush_throwsAlreadyRegistered() {
        User draftUser = UserFixture.builder()
                .userId(10L)
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone(OTHER_PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        when(userRepository.findActiveByProviderAndEmailForUpdate(OAuthProvider.KAKAO, "user1@example.com"))
                .thenReturn(Optional.of(draftUser));
        doThrow(new DataIntegrityViolationException("users_phone_unique"))
                .when(userRepository)
                .flush();

        assertThatThrownBy(() -> loginWithVerifiedPhone(OAuthProvider.KAKAO, "user1@example.com", PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);

        verify(propertyAppender, never()).provisionInitialProperty(any());
        verify(loginTokenIssuer, never()).issue(any());
    }

    @Test
    @DisplayName("DRAFT 유저가 인증번호를 확인하면 VERIFIED로 바꾸고 최초 건물과 로그인 토큰을 생성한다")
    void confirm_validCode_verifiesCurrentUser() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        givenActiveUser(user);
        givenValidVerification("123456");
        when(loginTokenIssuer.issue(10L)).thenReturn(new TokenPair("access", "refresh"));

        LoginResponse response =
                authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("123456"));

        assertThat(response.result()).isEqualTo(AuthResult.SUCCESS);
        assertThat(response.userId()).isEqualTo(10L);
        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isEqualTo("refresh");
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.VERIFIED);
        assertThat(user.getUserStatus()).isEqualTo(UserStatus.VERIFIED);
        InOrder lockOrder = inOrder(userRepository, phoneVerificationRepository, loginTokenIssuer);
        lockOrder.verify(userRepository).findActiveByUserIdForUpdate(10L);
        lockOrder.verify(phoneVerificationRepository).findActiveByUserId(10L);
        lockOrder.verify(loginTokenIssuer).issue(10L);
        verify(userRepository).flush();
        verify(propertyAppender).provisionInitialProperty(10L);
        verifyDeletedVerification();
    }

    @Test
    @DisplayName("같은 전화번호가 이미 인증 완료 상태면 인증번호 확인을 거부한다")
    void confirm_phoneAlreadyVerified_throwsAlreadyRegistered() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        givenActiveUser(user);
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull(PHONE, UserStatus.DRAFT))
                .thenReturn(true);

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("123456")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);
        verify(phoneVerificationRepository, never()).findActiveByUserId(10L);
    }

    @Test
    @DisplayName("동시에 같은 전화번호가 인증 완료되면 DB 제약 충돌을 PHONE_ALREADY_REGISTERED로 변환한다")
    void confirm_phoneUniqueConstraintViolation_throwsAlreadyRegistered() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        givenActiveUser(user);
        givenValidVerification("123456");
        doThrow(new DataIntegrityViolationException("users_phone_unique"))
                .when(userRepository)
                .flush();

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("123456")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_REGISTERED);
        verifyNotDeletedVerification();
        verify(loginTokenIssuer, never()).issue(10L);
    }

    @Test
    @DisplayName("인증번호가 틀리면 PHONE_VERIFICATION_INVALID를 던지고 인증번호를 유지한다")
    void confirm_wrongCode_throwsInvalidAndKeepsVerificationCode() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        givenActiveUser(user);
        givenValidVerification("123456");

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("000000")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_VERIFICATION_INVALID);
        verifyNotDeletedVerification();
        verifyNoInteractions(loginTokenIssuer);
    }

    @Test
    @DisplayName("인증번호가 만료되어 DB에 없으면 PHONE_VERIFICATION_EXPIRED를 던진다")
    void confirm_expiredCode_throwsExpired() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.DRAFT)
                .build();
        givenActiveUser(user);
        when(phoneVerificationRepository.findActiveByUserId(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("123456")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_VERIFICATION_EXPIRED);
    }

    @Test
    @DisplayName("DRAFT가 아닌 유저가 인증번호를 확인하면 INVALID_REQUEST를 던진다")
    void confirm_verifiedUser_throwsInvalidRequest() {
        User user = UserFixture.builder()
                .userId(10L)
                .phone(PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        givenActiveUser(user);

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(10L, new ConfirmPhoneVerificationCommand("123456")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private LoginResponse send(OAuthProvider provider, String email, String phone) {
        PhoneVerificationCommand command =
                new PhoneVerificationCommand(contractProvider(provider), "oauth-token", phone, null);
        when(authenticator.authenticate(command)).thenReturn(new OAuthUserInfo(email, null));
        return authService.sendPhoneVerification(command);
    }

    private LoginResponse sendAppleDraft(User draft) {
        PhoneVerificationCommand command =
                new PhoneVerificationCommand(ExternalOAuthProvider.APPLE, "identity-token", draft.getPhone(), null);
        when(authenticator.authenticate(command))
                .thenReturn(new OAuthUserInfo(draft.getEmail(), null, "apple-subject"));
        when(appleEnrollment.prepareDraft("apple-subject", draft.getEmail(), draft.getPhone(), null))
                .thenReturn(draft);
        return authService.sendPhoneVerification(command);
    }

    private LoginResponse loginWithVerifiedPhone(OAuthProvider provider, String email, String phone) {
        LoginCommand command = new LoginCommand(contractProvider(provider), "oauth-token");
        when(authenticator.authenticate(command)).thenReturn(new OAuthUserInfo(email, phone));
        return authService.login(command);
    }

    /** 공개 계약 enum은 도메인 enum과 같은 이름을 쓴다. 운영 코드는 계약에서 도메인 방향 변환만 사용한다. */
    private static ExternalOAuthProvider contractProvider(OAuthProvider provider) {
        return ExternalOAuthProvider.valueOf(provider.name());
    }

    private void givenActiveUser(User user) {
        when(userRepository.findActiveByUserIdForUpdate(user.getUserId())).thenReturn(Optional.of(user));
    }

    private void givenValidVerification(String code) {
        PhoneVerification verification =
                PhoneVerification.create(10L, PHONE, code, LocalDateTime.ofInstant(NOW.plusSeconds(60), SEOUL));
        when(phoneVerificationRepository.findActiveByUserId(10L)).thenReturn(Optional.of(verification));
    }

    private void assertSentCodeDelegatedFor(Long userId, String phone) {
        InOrder order = inOrder(smsClient, verificationCodeWriter);
        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);
        order.verify(smsClient).sendVerificationCode(eq(phone), codeCaptor.capture());
        String sentCode = codeCaptor.getValue();
        assertThat(sentCode).matches("[0-9]{6}");

        order.verify(verificationCodeWriter).replaceCode(eq(userId), eq(phone), eq(sentCode), eq(180000L));
    }

    private void verifyDeletedVerification() {
        PhoneVerification verification =
                phoneVerificationRepository.findActiveByUserId(10L).orElseThrow();
        assertThat(verification.isDeleted()).isTrue();
    }

    private void verifyNotDeletedVerification() {
        PhoneVerification verification =
                phoneVerificationRepository.findActiveByUserId(10L).orElseThrow();
        assertThat(verification.isDeleted()).isFalse();
    }
}
