package com.landy.core.user.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;

@ExtendWith(MockitoExtension.class)
class UserNotificationSettingsUpdaterTest {

    @Mock
    private UserRepository userRepository;

    private UserNotificationSettingsUpdater updater;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        updater = new UserNotificationSettingsUpdater(new UserReader(userRepository));
    }

    @Test
    @DisplayName("알림 설정 수정은 유저가 없으면 USER_NOT_FOUND 예외가 발생한다")
    void updateNotificationSettingsValidatesUser() {
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.empty());

        assertThatThrownBy(
                        () -> updater.update(1L, new UpdateNotificationSettingsCommand(true, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void commandUpdatesKeepIndependentNotificationFlagsAcrossRequests() {
        User user = UserFixture.builder().userId(1L).build();
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(user));
        assertThat(user.getNotifyContractStart()).isFalse();
        updater.update(1L, new UpdateNotificationSettingsCommand(null, null, null, true, null));
        updater.update(1L, new UpdateNotificationSettingsCommand(null, null, null, null, false));
        updater.update(1L, new UpdateNotificationSettingsCommand(false, null, null, null, null));
        assertThat(user.getNotifyDue()).isFalse();
        assertThat(user.isAlimtalkEnabled()).isFalse();
        assertThat(user.getNotifyOverdue()).isTrue();
        assertThat(user.getNotifyContractExpiry()).isTrue();
        assertThat(user.getNotifyContractStart()).isTrue();
        updater.update(1L, new UpdateNotificationSettingsCommand(null, null, null, null, true));
        updater.update(1L, new UpdateNotificationSettingsCommand(null, null, false, null, null));
        assertThat(user.isAlimtalkEnabled()).isTrue();
        assertThat(user.getNotifyContractExpiry()).isFalse();
        assertThat(user.getNotifyContractStart()).isTrue();
        updater.update(1L, new UpdateNotificationSettingsCommand(null, null, null, false, null));
        assertThat(user.getNotifyContractStart()).isFalse();
        assertThat(user.getNotifyDue()).isFalse();
        updater.update(1L, new UpdateNotificationSettingsCommand(null, false, null, null, null));
        assertThat(user.getNotifyOverdue()).isFalse();
        updater.update(1L, new UpdateNotificationSettingsCommand(null, true, null, null, null));
        assertThat(user.getNotifyOverdue()).isTrue();
        assertThat(user.isAlimtalkEnabled()).isTrue();
        assertThat(user.getNotifyContractExpiry()).isFalse();
    }
}
