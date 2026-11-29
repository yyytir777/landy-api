package com.landy.core.user.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.AccountDeletionManager;
import com.landy.core.user.implementation.UserNotificationSettingsUpdater;
import com.landy.core.user.implementation.UserProfileLoadedEventPublisher;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.implementation.UserResponseMapper;
import com.landy.core.user.implementation.UserWriter;
import com.landy.usecases.user.application.UserUseCase;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;
import com.landy.usecases.user.application.dto.UserNotificationSettingsResponse;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;

/** 본인 정보·설정·탈퇴를 조립한다. Apple 외부 철회는 트랜잭션 밖에서, 로컬 삭제는 별도 작업에서 커밋한다. */
@Service
@RequiredArgsConstructor
public class UserService implements UserUseCase {

    private final UserReader userReader;
    private final UserWriter userWriter;
    private final UserNotificationSettingsUpdater userNotificationSettingsUpdater;
    private final UserProfileLoadedEventPublisher userProfileLoadedEventPublisher;
    private final AccountDeletionManager accountDeletionManager;

    @Transactional(readOnly = true)
    @Override
    public UserResponse getMe(Long userId) {
        User activeUser = userReader.getActive(userId);
        userProfileLoadedEventPublisher.publish(activeUser);
        return UserResponseMapper.toUserResponse(activeUser);
    }

    @Override
    public void deleteMe(Long userId) {
        accountDeletionManager.deleteMe(userId);
    }

    @Override
    public void deleteMe(Long userId, UserWithdrawalCommand command) {
        accountDeletionManager.deleteMe(userId, command);
    }

    @Transactional
    @Override
    public void completeOnboarding(Long userId) {
        User activeUser = userReader.getActive(userId);
        userWriter.completeOnboarding(activeUser);
    }

    @Transactional(readOnly = true)
    @Override
    public UserNotificationSettingsResponse getNotificationSettings(Long userId) {
        User activeUser = userReader.getActive(userId);
        return UserResponseMapper.toNotificationSettingsResponse(activeUser);
    }

    @Transactional
    @Override
    public UserNotificationSettingsResponse updateNotificationSettings(
            Long userId, UpdateNotificationSettingsCommand command) {
        User user = userNotificationSettingsUpdater.update(userId, command);
        return UserResponseMapper.toNotificationSettingsResponse(user);
    }
}
