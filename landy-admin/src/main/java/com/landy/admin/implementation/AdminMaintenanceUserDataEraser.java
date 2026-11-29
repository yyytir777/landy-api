package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.config.AdminClockConfig;

/**
 * 관리자 대행 탈퇴에서 집수리 요청 접근을 막고 사진의 재시도 가능한 삭제 의도를 남긴다. 외부 파일 삭제는 배치의 사진 정리가 맡는다.
 * 호출자 트랜잭션 안에서 실행한다.
 *
 * <p>사진 완료·정리 작업과 같은 요청 행을 먼저 잠가 직렬화한다. 이미 삭제된 요청도 잠그고, 최초 삭제 시각과 PURGED 사진은 그대로 둔다.
 */
@Component
@RequiredArgsConstructor
public class AdminMaintenanceUserDataEraser {

    private final JdbcTemplate jdbcTemplate;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 요청 → 견적 → 정정 이력 → 사진 순서로 정리한다. */
    public void eraseForUser(Long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        // 이미 삭제된 부모도 잠가 진행 중인 사진 완료/정리와 동일한 직렬화 경계를 유지한다.
        jdbcTemplate.update("""
                UPDATE maintenance_requests
                SET deleted_at = COALESCE(deleted_at, ?), updated_at = ?
                WHERE user_id = ?
                """, now, now, userId);
        jdbcTemplate.update("""
                UPDATE maintenance_quotes
                SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL AND request_id IN (
                    SELECT request_id FROM maintenance_requests WHERE user_id = ?
                )
                """, now, now, userId);
        // 정정 사유와 운영 메모를 담은 과거 스냅샷도 소유자 탈퇴와 함께 접근을 차단한다.
        jdbcTemplate.update("""
                UPDATE maintenance_quote_corrections
                SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL AND request_id IN (
                    SELECT request_id FROM maintenance_requests WHERE user_id = ?
                )
                """, now, now, userId);
        // READY와 deleted_at는 같은 UPDATE에서 전환한다. UPLOADING의 안전 대기 기준은 그대로 둔다.
        jdbcTemplate.update("""
                UPDATE maintenance_request_photos
                SET deleted_at = COALESCE(deleted_at, ?), updated_at = ?, status = 'PURGE_PENDING'
                WHERE user_id = ? AND status <> 'PURGED'
                """, now, now, userId);
    }
}
