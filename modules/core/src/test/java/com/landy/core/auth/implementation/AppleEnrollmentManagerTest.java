package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.apple.AppleTokenCipher;
import com.landy.core.auth.infra.apple.AppleTokenClient;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AppleEnrollmentManagerTest {

    @Mock
    private AppleCredentialRepository appleCredentialRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private AppleTokenClient appleTokenClient;

    @Mock
    private AppleTokenCipher appleTokenCipher;

    private AppleEnrollmentManager enrollment;

    @BeforeEach
    void setUp() {
        // 트랜잭션 경계는 AppleDraftRecorder의 @Transactional이 소유한다. 단위 테스트는 프록시 없이 실제 객체를 엮는다.
        enrollment = new AppleEnrollmentManager(
                new com.landy.core.auth.implementation.AppleCredentialReader(appleCredentialRepository, userRepository),
                new com.landy.core.auth.implementation.AppleTokenManager(appleTokenClient, appleTokenCipher),
                new AppleDraftWriter(
                        userRepository, appleCredentialRepository, new ReviewPhonePolicy("010-0000-0000", "")));
    }

    @Test
    @DisplayName("Apple 최초 가입은 code를 교환해 DRAFT user와 암호화 credential을 저장한다")
    void prepareDraftCreatesUserAndEncryptedCredential() {
        User saved = appleUser(10L, UserStatus.DRAFT);
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("apple-subject"))
                .thenReturn(Optional.empty());
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull("010-1234-5678", UserStatus.DRAFT))
                .thenReturn(false);
        when(appleTokenClient.exchange("authorization-code")).thenReturn("refresh-token");
        when(appleTokenCipher.encrypt("refresh-token")).thenReturn("encrypted-token");
        when(userRepository.save(any(User.class))).thenReturn(saved);

        User result =
                enrollment.prepareDraft("apple-subject", "relay@example.com", "010-1234-5678", "authorization-code");

        assertThat(result).isSameAs(saved);
        ArgumentCaptor<User> user = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(user.capture());
        assertThat(user.getValue().getProvider()).isEqualTo(OAuthProvider.APPLE);
        assertThat(user.getValue().getEmail()).isEqualTo("relay@example.com");
        ArgumentCaptor<AppleCredential> credential = ArgumentCaptor.forClass(AppleCredential.class);
        verify(appleCredentialRepository).save(credential.capture());
        assertThat(credential.getValue().getUserId()).isEqualTo(10L);
        assertThat(credential.getValue().getSubject()).isEqualTo("apple-subject");
        assertThat(credential.getValue().getEncryptedRefreshToken()).isEqualTo("encrypted-token");
    }

    @Test
    @DisplayName("기존 Apple DRAFT는 authorization code를 다시 교환하지 않고 phone만 수정한다")
    void prepareDraftResumesExistingCredentialWithoutExchange() {
        AppleCredential credential = AppleCredential.create(10L, "apple-subject", "encrypted");
        User draft = appleUser(10L, UserStatus.DRAFT);
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("apple-subject"))
                .thenReturn(Optional.of(credential));
        when(userRepository.findActiveByUserIdForUpdate(10L)).thenReturn(Optional.of(draft));

        User result = enrollment.prepareDraft("apple-subject", "relay@example.com", "010-9999-8888", null);

        assertThat(result).isSameAs(draft);
        assertThat(draft.getPhone()).isEqualTo("010-9999-8888");
        verify(appleTokenClient, never()).exchange(any());
    }

    @Test
    @DisplayName("신규 Apple subject에 authorization code가 없으면 요청 오류로 거절한다")
    void prepareDraftRequiresAuthorizationCodeForNewSubject() {
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("new-subject"))
                .thenReturn(Optional.empty());

        assertError(
                () -> enrollment.prepareDraft("new-subject", "relay@example.com", "010-1234-5678", null),
                ErrorCode.REQUEST_BODY_INVALID);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("이미 인증된 phone이면 code 교환과 local 저장을 하지 않는다")
    void prepareDraftRejectsRegisteredPhoneBeforeExchange() {
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("new-subject"))
                .thenReturn(Optional.empty());
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull("010-1234-5678", UserStatus.DRAFT))
                .thenReturn(true);

        assertError(
                () -> enrollment.prepareDraft(
                        "new-subject", "relay@example.com", "010-1234-5678", "authorization-code"),
                ErrorCode.PHONE_ALREADY_REGISTERED);
        verify(appleTokenClient, never()).exchange(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("감싼 원인의 users_phone_unique 위반은 대소문자와 무관하게 철회 뒤 전화번호 중복으로 바꾼다")
    void createDraftMapsWrappedCaseInsensitivePhoneUniqueViolationAfterRevoke() {
        givenNewSubjectExchanged();
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "could not execute statement",
                        new IllegalStateException(
                                "ERROR: duplicate key value violates unique constraint \"USERS_PHONE_UNIQUE\"")));

        assertError(this::prepareNewDraft, ErrorCode.PHONE_ALREADY_REGISTERED);

        InOrder revokeBeforeMapping = inOrder(appleTokenClient);
        revokeBeforeMapping.verify(appleTokenClient).exchange("authorization-code");
        revokeBeforeMapping.verify(appleTokenClient).revoke("refresh-token");
    }

    @Test
    @DisplayName("다른 DB 제약 위반은 철회 뒤 원래 예외 그대로 다시 던진다")
    void createDraftRethrowsOtherIntegrityViolationUnchanged() {
        givenNewSubjectExchanged();
        DataIntegrityViolationException failure = new DataIntegrityViolationException(
                "could not execute statement", new IllegalStateException("violates constraint \"users_email_check\""));
        when(userRepository.save(any(User.class))).thenThrow(failure);

        assertThatThrownBy(this::prepareNewDraft).isSameAs(failure);
        verify(appleTokenClient).revoke("refresh-token");
    }

    @Test
    @DisplayName("DB 제약이 아닌 실행 예외는 메시지가 같아도 원래 예외 그대로 다시 던진다")
    void createDraftRethrowsPlainRuntimeExceptionUnchanged() {
        givenNewSubjectExchanged();
        IllegalStateException failure = new IllegalStateException("users_phone_unique");
        when(userRepository.save(any(User.class))).thenThrow(failure);

        assertThatThrownBy(this::prepareNewDraft).isSameAs(failure);
        verify(appleTokenClient).revoke("refresh-token");
    }

    @Test
    @DisplayName("정리용 철회가 다른 실행 예외로 실패해도 원래 가입 오류의 변환 결과를 유지한다")
    void revokeFailureKeepsOriginalMappedEnrollmentError(CapturedOutput output) {
        givenNewSubjectExchanged();
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key: users_phone_unique"));
        doThrow(new IllegalStateException("client secret unavailable"))
                .when(appleTokenClient)
                .revoke("refresh-token");

        assertError(this::prepareNewDraft, ErrorCode.PHONE_ALREADY_REGISTERED);
        assertThat(output)
                .contains("Apple refresh token best-effort revoke failed")
                .contains(IllegalStateException.class.getName())
                .doesNotContain("refresh-token")
                .doesNotContain("authorization-code")
                .doesNotContain("010-1234-5678")
                .doesNotContain("client secret unavailable");
    }

    @Test
    @DisplayName("정리용 철회 실패는 매핑되지 않는 원래 예외도 가리지 않는다")
    void revokeFailureKeepsOriginalUnmappedEnrollmentError() {
        givenNewSubjectExchanged();
        IllegalStateException failure = new IllegalStateException("insert failed");
        when(userRepository.save(any(User.class))).thenThrow(failure);
        doThrow(BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED))
                .when(appleTokenClient)
                .revoke("refresh-token");

        assertThatThrownBy(this::prepareNewDraft).isSameAs(failure);
    }

    private void givenNewSubjectExchanged() {
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("new-subject"))
                .thenReturn(Optional.empty());
        when(userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull("010-1234-5678", UserStatus.DRAFT))
                .thenReturn(false);
        when(appleTokenClient.exchange("authorization-code")).thenReturn("refresh-token");
        when(appleTokenCipher.encrypt("refresh-token")).thenReturn("encrypted-token");
    }

    private void prepareNewDraft() {
        enrollment.prepareDraft("new-subject", "relay@example.com", "010-1234-5678", "authorization-code");
    }

    private User appleUser(Long userId, UserStatus status) {
        return UserFixture.builder()
                .userId(userId)
                .provider(OAuthProvider.APPLE)
                .email("relay@example.com")
                .phone("010-1234-5678")
                .userStatus(status)
                .build();
    }

    private void assertError(Runnable action, ErrorCode errorCode) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(errorCode);
    }
}
