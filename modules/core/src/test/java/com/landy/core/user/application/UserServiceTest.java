package com.landy.core.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.event.UserProfileLoadedEvent;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.AccountDeletionManager;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.usecases.user.application.type.ExternalUserStatus;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private AccountDeletionManager accountDeletionManager;

    private UserService userService() {
        com.landy.core.user.implementation.UserReader reader =
                new com.landy.core.user.implementation.UserReader(userRepository);
        com.landy.core.user.implementation.UserWriter writer =
                new com.landy.core.user.implementation.UserWriter(java.time.Clock.systemUTC());
        return new UserService(
                reader,
                writer,
                new com.landy.core.user.implementation.UserNotificationSettingsUpdater(reader),
                new com.landy.core.user.implementation.UserProfileLoadedEventPublisher(eventPublisher),
                accountDeletionManager);
    }

    @Test
    @DisplayName("내 정보 조회 시 본인 정보와 가입일을 반환한다")
    void getMeReturnsCurrentUserInfo() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 5, 1, 10, 0);
        User user = UserFixture.builder()
                .userId(1L)
                .userStatus(UserStatus.VERIFIED)
                .email("landy-owner@privaterelay.appleid.com")
                .createdAt(createdAt)
                .build();
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(user));

        UserResponse response = userService().getMe(1L);

        assertThat(response.userId()).isEqualTo(1L);
        assertThat(response.phone()).isEqualTo("010-1234-5678");
        assertThat(response.email()).isEqualTo("landy-owner@privaterelay.appleid.com");
        assertThat(response.userStatus()).isEqualTo(ExternalUserStatus.VERIFIED);
        assertThat(response.phoneVerified()).isTrue();
        assertThat(response.notifyDue()).isTrue();
        assertThat(response.notifyOverdue()).isTrue();
        assertThat(response.createdAt()).isEqualTo(createdAt);
        verify(eventPublisher, times(1)).publishEvent(new UserProfileLoadedEvent(1L));
    }

    @Test
    @DisplayName("내 정보 조회 시 유저가 없으면 USER_NOT_FOUND 예외가 발생한다")
    void getMeThrowsUserNotFoundWhenMissing() {
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService().getMe(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("온보딩 완료 처리 시 유저 상태가 ONBOARDED가 된다")
    void completeOnboardingMarksUserOnboarded() {
        User user = UserFixture.builder()
                .userId(1L)
                .phone("010-0000-0001")
                .userStatus(UserStatus.VERIFIED)
                .build();
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(user));

        userService().completeOnboarding(1L);

        assertThat(user.getUserStatus()).isEqualTo(UserStatus.ONBOARDED);
    }

    private User user(Long userId) {
        return UserFixture.builder()
                .userId(userId)
                .phone("010-0000-%04d".formatted(userId))
                .build();
    }
}
