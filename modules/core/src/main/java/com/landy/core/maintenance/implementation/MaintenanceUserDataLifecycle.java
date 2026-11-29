package com.landy.core.maintenance.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;

/** 회원 탈퇴 트랜잭션에서 요청 접근을 차단하고 사진의 재시도 가능한 삭제 의도를 보존한다. */
@Component
@Order(45)
@RequiredArgsConstructor
public class MaintenanceUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    /**
     * 탈퇴 조립 단계에서 유지보수 데이터 정리 기여자를 구분하는 고유 이름을 반환한다.
     */
    @Override
    public String context() {
        return "maintenance";
    }

    /** 사진 완료·정리와 같은 요청 행부터 잠근다. 외부 파일 삭제는 별도 정리 작업이 수행한다. */
    @Override
    @Transactional
    public void deleteForUser(Long userId) {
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
