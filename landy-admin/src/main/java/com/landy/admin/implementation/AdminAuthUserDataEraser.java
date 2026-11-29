package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.config.AdminClockConfig;

/**
 * 관리자 대행 탈퇴에서 refresh 토큰·전화 인증·Apple credential을 삭제 표시한다. 탈퇴 사용자의 세션 회전과 재로그인 연결을 끊는다.
 * Apple 계정이면 철회 뒤 credential 행을 탈퇴 트랜잭션 끝에서 따로 물리 삭제한다. 호출자 트랜잭션 안에서 실행한다.
 */
@Component
@RequiredArgsConstructor
public class AdminAuthUserDataEraser {

    private final JdbcTemplate jdbcTemplate;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 인증 테이블의 활성 행에 같은 삭제 시각을 기록한다. */
    public void eraseForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        softDelete("refresh_tokens", userId, deletedAt);
        softDelete("phone_verifications", userId, deletedAt);
        // Apple이 아닌 경로나 credential 물리 삭제 전에도 PII가 활성으로 남지 않게 삭제 표시한다.
        softDelete("apple_credentials", userId, deletedAt);
    }

    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}
