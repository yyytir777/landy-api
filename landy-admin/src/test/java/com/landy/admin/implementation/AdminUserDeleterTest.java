package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.domain.entity.AdminAppleCredential;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.apple.AdminAppleTokenCipher;
import com.landy.admin.infra.apple.AdminAppleTokenRevoker;
import com.landy.admin.infra.persistence.AdminAppleCredentialRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserFcmTokenQueryRepository;

@ExtendWith(MockitoExtension.class)
class AdminUserDeleterTest {

    @Mock
    private AdminUserAccountRepository accountRepository;

    @Mock
    private AdminAppleCredentialRepository appleCredentialRepository;

    @Mock
    private AdminAppleTokenCipher appleTokenCipher;

    @Mock
    private AdminAppleTokenRevoker appleTokenRevoker;

    @Mock
    private AdminUserDeletionWriter localDeletion;

    @Test
    @DisplayName("admin 대행 삭제는 Apple 철회 성공 시 철회 후 local 탈퇴를 실행한다")
    void deleteRevokesAppleTokenBeforeLocalDeletion() {
        givenActiveUser(AdminOAuthProvider.APPLE);
        givenCredential("encrypted-token");
        when(appleTokenCipher.decrypt("encrypted-token")).thenReturn("refresh-token");

        deleter().delete(1L);

        InOrder order = inOrder(appleTokenRevoker, localDeletion);
        order.verify(appleTokenRevoker).revoke("refresh-token");
        order.verify(localDeletion).deleteAppleUser(1L);
    }

    @Test
    @DisplayName("admin 대행 삭제는 Apple 철회가 실패해도 local 탈퇴를 진행한다 (best-effort)")
    void deleteProceedsWhenRevocationFails() {
        givenActiveUser(AdminOAuthProvider.APPLE);
        givenCredential("encrypted-token");
        when(appleTokenCipher.decrypt("encrypted-token")).thenReturn("refresh-token");
        doThrow(AdminException.of(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED))
                .when(appleTokenRevoker)
                .revoke("refresh-token");

        deleter().delete(1L);

        verify(localDeletion).deleteAppleUser(1L);
    }

    @Test
    @DisplayName("admin 대행 삭제는 저장된 토큰을 복호화하지 못해도 철회 없이 local 탈퇴를 진행한다")
    void deleteProceedsWhenStoredTokenCannotBeDecrypted() {
        givenActiveUser(AdminOAuthProvider.APPLE);
        givenCredential("broken");
        when(appleTokenCipher.decrypt("broken")).thenThrow(new IllegalArgumentException("Invalid Apple token"));

        deleter().delete(1L);

        verify(appleTokenRevoker, never()).revoke(any());
        verify(localDeletion).deleteAppleUser(1L);
    }

    @Test
    @DisplayName("admin 대행 삭제는 Apple credential이 없으면 철회 없이 일반 탈퇴로 진행한다")
    void deleteFallsBackToLocalDeletionWithoutCredential() {
        givenActiveUser(AdminOAuthProvider.APPLE);
        when(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.empty());

        deleter().delete(1L);

        verify(appleTokenRevoker, never()).revoke(any());
        verify(localDeletion).delete(1L);
    }

    @Test
    @DisplayName("admin 대행 삭제는 비Apple 사용자를 일반 탈퇴로 위임한다")
    void deleteDelegatesNonAppleUserToLocalDeletion() {
        givenActiveUser(AdminOAuthProvider.KAKAO);

        deleter().delete(1L);

        verify(localDeletion).delete(1L);
        verifyNoInteractions(appleCredentialRepository, appleTokenRevoker);
    }

    @Test
    @DisplayName("없거나 이미 삭제된 사용자는 철회·로컬 삭제 없이 사용자 없음으로 거절한다")
    void deleteRejectsMissingUserBeforeAnySideEffect() {
        when(accountRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> deleter().delete(1L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(appleCredentialRepository, appleTokenRevoker, localDeletion);
    }

    private AdminUserDeleter deleter() {
        AdminUserReader users = new AdminUserReader(accountRepository, mock(AdminUserFcmTokenQueryRepository.class));
        return new AdminUserDeleter(
                users, appleCredentialRepository, appleTokenCipher, appleTokenRevoker, localDeletion);
    }

    private void givenActiveUser(AdminOAuthProvider provider) {
        AdminUserAccount user = mock(AdminUserAccount.class);
        when(user.getProvider()).thenReturn(provider);
        when(accountRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(user));
    }

    private void givenCredential(String encryptedToken) {
        AdminAppleCredential credential = mock(AdminAppleCredential.class);
        when(credential.getEncryptedRefreshToken()).thenReturn(encryptedToken);
        when(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(credential));
    }
}
