package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 관리자 자신의 권한과 계정을 보호하고, 대행 세션 발급을 허용한 대상을 감사 로그에 남긴다. */
@Slf4j
@Component
public class AdminUserAccessPolicy {

    /** 관리자가 자기 역할을 바꾸어 운영 접근을 잃지 않도록 본인 대상 변경을 거절한다. */
    public void requireRoleChangeAllowed(Long adminId, Long userId) {
        if (adminId.equals(userId)) {
            throw AdminException.of(AdminErrorCode.ADMIN_CANNOT_DEMOTE_SELF);
        }
    }

    /** 관리자 삭제 기능으로 자기 계정을 제거하지 못하도록 본인 대상을 거절한다. */
    public void requireDeletionAllowed(Long adminId, Long userId) {
        if (adminId.equals(userId)) {
            throw AdminException.of(AdminErrorCode.ADMIN_CANNOT_DELETE_SELF);
        }
    }

    /** 다른 관리자 계정의 대행 로그인을 차단하고 허용된 발급 요청의 관리자·대상 ID를 감사 기록에 남긴다. */
    public void authorizeImpersonation(Long adminId, Long userId, AdminUserAccount user) {
        if (!adminId.equals(userId) && user.isAdmin()) {
            throw AdminException.of(AdminErrorCode.ADMIN_CANNOT_IMPERSONATE_ADMIN);
        }
        // 감사 기록이지 조치가 필요한 이상 징후는 아니므로 info로 남긴다.
        log.info("admin impersonation: adminId={}, targetUserId={}", adminId, userId);
    }
}
