package com.landy.admin.fixture;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 관리자 집수리 HTTP 테스트가 사용자 경로 없이 제출 뒤의 행을 고정 ID로 적재한다. 관리자는 이 행들을 만들지 않으므로 사용자 경로가
 * 남기는 컬럼 값만 SQL로 둔다. JSON 컬럼은 테스트 H2의 JSON 리터럴로 넣는다.
 */
public final class AdminMaintenanceSqlFixture {

    private final JdbcTemplate jdbc;
    private final LocalDateTime createdAt;

    public AdminMaintenanceSqlFixture(JdbcTemplate jdbc, LocalDateTime createdAt) {
        this.jdbc = jdbc;
        this.createdAt = createdAt;
    }

    /** 전화번호 인증을 마친 사용자다. role은 USER 또는 ADMIN이고 deletedAt이 있으면 탈퇴한 사용자다. */
    public void user(long userId, String role, LocalDateTime deletedAt) {
        jdbc.update(
                "insert into users (user_id, provider, email, user_status, notify_due, alimtalk_enabled,"
                        + " notify_overdue, notify_contract_expiry, role, created_at, updated_at, deleted_at)"
                        + " values (?, 'GOOGLE', ?, 'VERIFIED', true, true, true, true, ?, ?, ?, ?)",
                userId,
                userId + "@maintenance.test",
                role,
                ts(createdAt),
                ts(createdAt),
                ts(deletedAt));
    }

    /** 운영자가 적재한 활성 업체다. 연락처는 비어 있을 수 있다. */
    public void vendor(long vendorId, String name, String phone) {
        jdbc.update(
                "insert into maintenance_vendors (vendor_id, name, categories, status, phone, created_at, updated_at)"
                        + " values (?, ?, JSON '[\"CLEANING\"]', 'ACTIVE', ?, ?, ?)",
                vendorId,
                name,
                phone,
                ts(createdAt),
                ts(createdAt));
    }

    /**
     * 요청 행이다. 제출 뒤 상태처럼 초안 업체 선택은 비우고 처리 상태는 대기로 둔다. 그 밖의 컬럼은 호출자가 UPDATE로 바꾼다.
     */
    public void request(
            long requestId,
            long userId,
            String status,
            String category,
            String description,
            String timing,
            LocalDateTime submittedAt) {
        jdbc.update(
                "insert into maintenance_requests (request_id, user_id, category, description,"
                        + " preferred_timing, draft_vendor_ids, status, processing_status, submitted_at, created_at,"
                        + " updated_at) values (?, ?, ?, ?, ?, JSON '[]', ?, 'WAITING', ?, ?, ?)",
                requestId,
                userId,
                category,
                description,
                timing,
                status,
                ts(submittedAt),
                ts(createdAt.plusMinutes(requestId % 100)),
                ts(createdAt));
    }

    /** 제출이 만든 견적 행이다. 처리 상태는 대기, 회신 가능 날짜는 빈 목록이며 그 밖의 컬럼은 호출자가 UPDATE로 바꾼다. */
    public void quote(long quoteId, long requestId, long vendorId, String vendorName, String status) {
        jdbc.update(
                "insert into maintenance_quotes (quote_id, request_id, vendor_id, vendor_name_snapshot, status,"
                        + " processing_status, available_dates, revision, created_at, updated_at)"
                        + " values (?, ?, ?, ?, ?, 'WAITING', JSON '[]', 0, ?, ?)",
                quoteId,
                requestId,
                vendorId,
                vendorName,
                status,
                ts(createdAt),
                ts(createdAt));
    }

    /** 요청 첨부 사진 행이다. 저장소 키와 확정 버전은 사용자 경로가 정한 값을 그대로 둔다. */
    public void photo(
            long photoId,
            long requestId,
            long userId,
            String status,
            String key,
            String version,
            String type,
            long size,
            LocalDateTime photoCreatedAt,
            LocalDateTime deletedAt) {
        jdbc.update(
                "insert into maintenance_request_photos (photo_id, request_id, user_id, storage_key, object_version_id,"
                        + " content_type, size_bytes, status, created_at, updated_at, deleted_at)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                photoId,
                requestId,
                userId,
                key,
                version,
                type,
                size,
                status,
                ts(photoCreatedAt),
                ts(photoCreatedAt),
                ts(deletedAt));
    }

    public static Timestamp ts(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }
}
