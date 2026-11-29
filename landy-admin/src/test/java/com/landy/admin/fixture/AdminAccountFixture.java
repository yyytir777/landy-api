package com.landy.admin.fixture;

import java.time.LocalDateTime;

import com.landy.admin.domain.type.UserRole;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/** 관리자 역할은 landy-admin의 users.role 매핑이 소유하므로, core로 저장한 테스트 사용자를 관리자 저장소로 승격한다. */
public final class AdminAccountFixture {

    private AdminAccountFixture() {}

    /** 저장된 활성 사용자를 ADMIN으로 바꾼다. 테스트 트랜잭션 안에서 호출하면 이후 인가 조회가 바뀐 역할을 읽는다. */
    public static void grantAdmin(AdminUserAccountRepository accounts, Long userId) {
        int updated = accounts.updateRole(userId, UserRole.ADMIN, LocalDateTime.now());
        if (updated != 1) {
            throw new IllegalStateException("관리자로 승격할 활성 일반 사용자가 없습니다: userId=" + userId);
        }
    }
}
