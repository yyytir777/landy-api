package com.landy.core.auth.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;

@Component
@Order(40)
@RequiredArgsConstructor
public class AuthUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    /**
     * 탈퇴 조립 단계에서 인증 데이터 정리 기여자를 구분하는 고유 이름을 반환한다.
     */
    @Override
    public String context() {
        return "auth";
    }

    /**
     * 탈퇴 트랜잭션에서 갱신 토큰·인증번호·Apple 자격 증명의 활성 상태를 함께 제거한다.
     */
    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        softDelete("refresh_tokens", userId, deletedAt);
        softDelete("phone_verifications", userId, deletedAt);
        // Apple 탈퇴 경로는 토큰 철회 후 credential을 물리 삭제하지만, 일반 탈퇴에서도 PII가 남지 않게 soft delete한다.
        softDelete("apple_credentials", userId, deletedAt);
    }

    /**
     * 지정한 인증 테이블의 활성 사용자 행에 같은 삭제 시각을 기록해 반복 정리를 안전하게 처리한다.
     */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}
