package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

@Component
@RequiredArgsConstructor
public class AdminUserWriter {

    private final AdminUserReader users;
    private final AdminUserAccountRepository accounts;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 삭제되지 않은 계정에 관리자 승격 또는 일반 사용자 전환을 적용한다. 본인 변경 허용 여부는 호출 전에 검증한다.
     * 없거나 삭제된 계정은 사용자 없음으로 거절하고, 이미 같은 역할이면 행을 바꾸지 않는다. 갱신 시각은 관리자 엔티티
     * 감사와 같은 관리자 Clock 기준이다.
     */
    public void changeRole(Long userId, UserRole role) {
        users.requireActiveExists(userId);
        accounts.updateRole(userId, role, LocalDateTime.now(clock));
    }

    /**
     * 삭제되지 않은 계정의 알림·알림톡 설정을 잠금 없이 부분 변경한다. null은 유지하고 명시한 false는 반영한다.
     * 임대인이 설정 화면에서 바꾸는 컬럼과 같다. 변경 감지로 실제로 바뀐 컬럼만 쓰므로 같은 값이면 UPDATE가 나가지
     * 않고, 같은 행의 탈퇴 시각이나 다른 설정도 덮어쓰지 않는다. 호출자 쓰기 트랜잭션 안에서 실행한다.
     */
    public void updateNotificationSettings(
            Long userId,
            Boolean notifyDue,
            Boolean notifyOverdue,
            Boolean notifyContractExpiry,
            Boolean notifyContractStart,
            Boolean alimtalkEnabled) {
        AdminUserAccount account = users.requireActive(userId);
        account.updateNotification(
                notifyDue, notifyOverdue, notifyContractExpiry, notifyContractStart, alimtalkEnabled);
    }
}
