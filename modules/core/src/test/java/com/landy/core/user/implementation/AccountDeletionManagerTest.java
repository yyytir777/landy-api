package com.landy.core.user.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.apple.AppleTokenCipher;
import com.landy.core.auth.infra.apple.AppleTokenClient;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.WithdrawalReason;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;
import com.landy.usecases.user.application.type.ExternalWithdrawalReason;

@ExtendWith(MockitoExtension.class)
class AccountDeletionManagerTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AppleCredentialRepository appleCredentialRepository;

    @Mock
    private AppleTokenCipher appleTokenCipher;

    @Mock
    private AppleTokenClient appleTokenClient;

    @Mock
    private UserDeletionWriter localDeletion;

    @Test
    @DisplayName("Apple 사용자는 refresh token을 철회한 뒤 local 탈퇴를 실행한다")
    void deleteMeRevokesAppleTokenBeforeLocalDeletion() {
        User user = user(OAuthProvider.APPLE);
        AppleCredential credential = AppleCredential.create(1L, "apple-subject", "encrypted-token");
        when(userRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user));
        when(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(credential));
        when(appleTokenCipher.decrypt("encrypted-token")).thenReturn("refresh-token");
        AccountDeletionManager manager = manager();

        manager.deleteMe(1L);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(appleTokenClient, localDeletion);
        order.verify(appleTokenClient).revoke("refresh-token");
        order.verify(localDeletion).deleteAppleUser(1L);
    }

    @Test
    @DisplayName("Apple token 철회가 실패하면 local 계정과 credential을 유지한다")
    void deleteMeKeepsLocalDataWhenRevocationFails() {
        User user = user(OAuthProvider.APPLE);
        AppleCredential credential = AppleCredential.create(1L, "apple-subject", "encrypted-token");
        when(userRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user));
        when(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(credential));
        when(appleTokenCipher.decrypt("encrypted-token")).thenReturn("refresh-token");
        org.mockito.Mockito.doThrow(BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED))
                .when(appleTokenClient)
                .revoke("refresh-token");
        AccountDeletionManager manager = manager();

        assertThatThrownBy(() -> manager.deleteMe(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        verify(localDeletion, never()).deleteAppleUser(1L);
        verify(localDeletion, never()).deleteMe(1L);
    }

    @Test
    @DisplayName("Kakao와 Google 탈퇴는 Apple 구성요소를 호출하지 않는다")
    void deleteMeForExistingProviderSkipsAppleComponents() {
        when(userRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user(OAuthProvider.GOOGLE)));
        AccountDeletionManager manager = manager();

        manager.deleteMe(1L);

        verify(localDeletion).deleteMe(1L);
        verify(appleCredentialRepository, never()).findByUserIdAndDeletedAtIsNull(1L);
        verify(appleTokenClient, never()).revoke(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("의견을 남긴 탈퇴는 정규화한 사유와 설명을 local 삭제에 함께 전달한다")
    void deleteMePassesNormalizedFeedbackToLocalDeletion() {
        when(userRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user(OAuthProvider.GOOGLE)));

        manager()
                .deleteMe(
                        1L,
                        new UserWithdrawalCommand(ExternalWithdrawalReason.MISSING_FEATURES, "\u00A0 필요한 기능 \u202F"));

        verify(localDeletion).deleteMe(1L, UserWithdrawalFeedback.of(WithdrawalReason.MISSING_FEATURES, "필요한 기능"));
        verifyNoInteractions(appleCredentialRepository, appleTokenClient, appleTokenCipher);
    }

    @Test
    @DisplayName("너무 긴 탈퇴 의견은 Apple credential과 token 철회에 접근하기 전에 거절한다")
    void oversizedFeedbackIsRejectedBeforeAppleRevocation() {
        org.mockito.Mockito.lenient()
                .when(userRepository.findByUserIdAndDeletedAtIsNull(1L))
                .thenReturn(Optional.of(user(OAuthProvider.APPLE)));

        assertThatThrownBy(() -> manager().deleteMe(1L, new UserWithdrawalCommand(null, "가".repeat(501))))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);

        verifyNoInteractions(appleCredentialRepository, appleTokenCipher, appleTokenClient, localDeletion);
    }

    @Test
    @DisplayName("의견이 있는 Apple 탈퇴도 철회 실패 시 local 계정과 사유를 저장하지 않는다")
    void feedbackIsNotSavedWhenAppleRevocationFails() {
        AppleCredential credential = AppleCredential.create(1L, "apple-subject", "encrypted-token");
        when(userRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user(OAuthProvider.APPLE)));
        when(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(credential));
        when(appleTokenCipher.decrypt("encrypted-token")).thenReturn("refresh-token");
        org.mockito.Mockito.doThrow(BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED))
                .when(appleTokenClient)
                .revoke("refresh-token");

        assertThatThrownBy(() ->
                        manager().deleteMe(1L, new UserWithdrawalCommand(ExternalWithdrawalReason.OTHER, "직접 남긴 이유")))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);

        verifyNoInteractions(localDeletion);
    }

    private AccountDeletionManager manager() {
        return new AccountDeletionManager(
                new com.landy.core.user.implementation.UserReader(userRepository),
                new com.landy.core.auth.implementation.AppleCredentialReader(appleCredentialRepository, userRepository),
                new com.landy.core.auth.implementation.AppleTokenManager(appleTokenClient, appleTokenCipher),
                localDeletion);
    }

    private User user(OAuthProvider provider) {
        return UserFixture.builder().userId(1L).provider(provider).build();
    }
}
