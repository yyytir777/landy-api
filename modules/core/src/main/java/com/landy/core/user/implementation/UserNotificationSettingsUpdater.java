package com.landy.core.user.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.user.domain.entity.User;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;

/** 본인 설정 변경에 활성 사용자 검사와 null 유지 정책을 적용한다. */
@Component
@RequiredArgsConstructor
public class UserNotificationSettingsUpdater {

    private final UserReader userReader;

    /**
     * 활성 계정의 알림·알림톡 설정을 부분 변경한다. null인 설정은 그대로 두고 명시된 false는 반영한다.
     * 직접 호출해도 같은 쓰기 트랜잭션을 연다.
     */
    @Transactional
    public User update(Long userId, UpdateNotificationSettingsCommand command) {
        User user = userReader.getActive(userId);
        user.updateNotification(
                command.notifyDue(),
                command.notifyOverdue(),
                command.notifyContractExpiry(),
                command.notifyContractStart(),
                command.alimtalkEnabled());
        return user;
    }
}
