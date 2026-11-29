package com.landy.core.user.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleCredentialRemover;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class UserDeletionWriterTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AppleCredentialRepository appleCredentialRepository;

    private UserDeletionWriter userDeletionWriter() {
        return new UserDeletionWriter(
                new UserReader(userRepository),
                new AppleCredentialReader(appleCredentialRepository, userRepository),
                new AppleCredentialRemover(appleCredentialRepository),
                new AccountDeletionCoordinator(List.of(), new UserWriter(Clock.systemUTC())));
    }

    @Test
    @DisplayName("회원 탈퇴 시 유저가 없으면 USER_NOT_FOUND 예외가 발생한다")
    void deleteMeThrowsUserNotFoundWhenMissing() {
        given(userRepository.findActiveByUserIdForUpdate(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userDeletionWriter().deleteMe(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    @DisplayName("Apple 탈퇴 시 credential이 없으면 APPLE_TOKEN_REVOCATION_FAILED 예외가 발생한다")
    void deleteAppleUserFailsWithoutCredential() {
        given(appleCredentialRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userDeletionWriter().deleteAppleUser(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
    }
}
