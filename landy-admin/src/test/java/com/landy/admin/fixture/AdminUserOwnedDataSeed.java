package com.landy.admin.fixture;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 회원 탈퇴 범위 검증용으로 한 사용자가 소유할 수 있는 모든 PostgreSQL 테이블에 행을 SQL로 심는다. 사용자 경로 타입을 쓰지 않는다.
 *
 * <p>직접 소유(user_id 또는 account_id)와 간접 소유(부모 행을 거쳐 소유) 테이블을 모두 채우고, 이미 삭제된 부모의 활성 자식, 정리 완료 사진처럼 탈퇴
 * 규칙이 갈라지는 행도 함께 만든다. 행마다 고유 값을 써서 같은 DB에 여러 사용자를 심어도 유니크 인덱스가 겹치지 않는다.
 */
public final class AdminUserOwnedDataSeed {

    /** 심은 행의 생성·갱신 시각이다. 탈퇴가 바꾼 행과 그대로 둔 행을 구분하는 기준이 된다. */
    public static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    /** 이미 삭제된 상태로 심은 행의 삭제 시각이다. 탈퇴가 이 시각을 덮어쓰지 않아야 한다. */
    public static final LocalDateTime PREVIOUSLY_DELETED_AT = LocalDateTime.of(2026, 2, 1, 9, 0);

    /**
     * 실행 가능·만료 시각이다. 관리자 컨텍스트의 기동 회수·만료 정리가 심은 작업을 먼저 처리하지 않도록 먼 미래로 둔다. 탈퇴 결과만
     * 행 변화로 남아야 대조할 수 있다.
     */
    private static final LocalDateTime FAR_FUTURE = LocalDateTime.of(2099, 1, 1, 0, 0);

    private AdminUserOwnedDataSeed() {}

    /** 사용자 한 명과 그 사용자의 소유 데이터를 심고 사용자 ID를 돌려준다. 호출 시점에 커밋된다(자동 커밋). */
    public static long seed(JdbcTemplate jdbc, String provider) {
        String unique = UUID.randomUUID().toString();
        long userId = id(jdbc, """
                INSERT INTO users (provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES (?, ?, 'VERIFIED', TRUE, TRUE, TRUE, TRUE, ?, ?) RETURNING user_id
                """, provider, unique + "@example.com", SEEDED_AT, SEEDED_AT);
        seedAuth(jdbc, userId, unique);
        long propertyId = id(jdbc, """
                INSERT INTO properties (user_id, name, address, created_at, updated_at)
                VALUES (?, '행복빌라', '서울', ?, ?) RETURNING property_id
                """, userId, SEEDED_AT, SEEDED_AT);
        long tenantId = seedRental(jdbc, userId, propertyId);
        seedManagementContacts(jdbc, userId, propertyId);
        seedNotification(jdbc, userId, tenantId, unique);
        seedSms(jdbc, userId, tenantId, propertyId);
        seedMaintenance(jdbc, userId, propertyId, unique);
        seedContract(jdbc, userId, propertyId, tenantId);
        seedSubscription(jdbc, userId, unique);
        seedUsage(jdbc, userId, unique);
        // 보존 대상이다.
        jdbc.update("""
                INSERT INTO translation_provider_call (id, account_id, started_at, leased_until)
                VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '28 seconds')
                """, UUID.randomUUID(), userId);
        jdbc.update("""
                INSERT INTO legacy_feedbacks (user_id, content, created_at, updated_at) VALUES (?, '피드백', ?, ?)
                """, userId, SEEDED_AT, SEEDED_AT);
        for (LocalDateTime deletedAt : new LocalDateTime[] {null, PREVIOUSLY_DELETED_AT}) {
            jdbc.update("""
                    INSERT INTO contract_registration_cancel_feedbacks
                        (user_id, reason, reason_detail, created_at, updated_at, deleted_at)
                    VALUES (?, 'OTHER', '취소 의견 원문', ?, ?, ?)
                    """, userId, SEEDED_AT, SEEDED_AT, deletedAt);
        }
        return userId;
    }

    private static void seedManagementContacts(JdbcTemplate jdbc, long userId, long propertyId) {
        for (LocalDateTime deletedAt : new LocalDateTime[] {null, PREVIOUSLY_DELETED_AT}) {
            long contactId = id(jdbc, """
                    INSERT INTO management_contacts (user_id, name, phone, created_at, updated_at, deleted_at)
                    VALUES (?, '전기 업체', '0212345678', ?, ?, ?) RETURNING management_contact_id
                    """, userId, SEEDED_AT, SEEDED_AT, deletedAt);
            // 이미 삭제된 연락처 아래 남은 활성 연결도 탈퇴가 정리해야 한다.
            jdbc.update("""
                    INSERT INTO management_contact_properties (management_contact_id, property_id, created_at, updated_at)
                    VALUES (?, ?, ?, ?)
                    """, contactId, propertyId, SEEDED_AT, SEEDED_AT);
        }
    }

    /** 탈퇴에도 지급·예약 근거를 보존하는지 다른 업무와 같은 DB 준비에서 확인한다. */
    private static void seedUsage(JdbcTemplate jdbc, long userId, String unique) {
        jdbc.update("""
                INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining,
                    contract_reserved, created_at, updated_at)
                VALUES (?, 30, 29, 1, 4, 1, ?, ?)
                """, userId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                VALUES (?, 'ALIMTALK', ?, FALSE, 'RESERVED', ?, ?)
                """, userId, "message-" + unique, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                VALUES (?, 'CONTRACT_REGISTRATION', ?, FALSE, 'RESERVED', ?, ?)
                """, userId, "contract-" + unique, SEEDED_AT, SEEDED_AT);
    }

    private static void seedSubscription(JdbcTemplate jdbc, long userId, String unique) {
        OffsetDateTime start = Instant.parse("2026-01-01T00:00:00Z").atOffset(ZoneOffset.UTC);
        OffsetDateTime future = FAR_FUTURE.atOffset(ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO subscription_grants (user_id, starts_at, expires_at, permanent, created_by_kind,
                    created_by_admin_id, reason, request_key, created_at, updated_at)
                VALUES (?, ?, ?, FALSE, 'ADMIN', 0, '운영 지원', ?, ?, ?)
                """, userId, start, future, "grant-" + unique, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO subscription_grants (user_id, starts_at, expires_at, permanent, created_by_kind,
                    created_by_operator, reason, request_key, revoked_at, revoke_reason, created_at, updated_at)
                VALUES (?, ?, NULL, TRUE, 'DB_OPERATOR', 'operator', '운영 지원', ?, ?, '이전 회수', ?, ?)
                """, userId, start, "revoked-" + unique, start.plusDays(1), SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO store_subscriptions (user_id, environment, revenuecat_subscription_id, product_id,
                    product_identifier, plan, store, status, gives_access, auto_renewal_status,
                    current_period_end, access_end, fetched_at, applied_generation, created_at, updated_at)
                VALUES (?, 'PRODUCTION', ?, 'product', 'landy_pro:monthly', 'MONTHLY', 'PLAY_STORE', 'ACTIVE', TRUE,
                    'WILL_RENEW', ?, ?, ?, 1, ?, ?)
                """, userId, "store-" + unique, future, future, start, SEEDED_AT, SEEDED_AT);
        long eventId = id(jdbc, """
                INSERT INTO revenuecat_webhook_events (project_id, event_id, environment, event_type, payload_hash,
                    raw_payload, target_user_ids, state, created_at, updated_at)
                VALUES ('project', ?, 'PRODUCTION', 'TRANSFER', 'hash', '{"event":"TRANSFER"}', ?, 'QUEUED', ?, ?)
                RETURNING revenuecat_webhook_event_id
                """, "event-" + unique, Long.toString(userId), SEEDED_AT, SEEDED_AT);
        long operationId = id(
                jdbc,
                """
                INSERT INTO subscription_ownership_operations (environment, dedup_key, member_user_ids,
                    source_webhook_event_id, state, claim_token, lease_until, next_attempt_at, created_at, updated_at)
                VALUES ('PRODUCTION', ?, ?, ?, 'PROCESSING', ?, ?, ?, ?, ?)
                RETURNING subscription_ownership_operation_id
                """,
                "operation-" + unique,
                Long.toString(userId),
                eventId,
                UUID.randomUUID(),
                future,
                future,
                SEEDED_AT,
                SEEDED_AT);
        jdbc.update("""
                INSERT INTO subscription_sync_requests (user_id, environment, requested_generation, applied_generation,
                    claimed_generation, claim_token, lease_until, state, group_operation_id, next_attempt_at, created_at, updated_at)
                VALUES (?, 'PRODUCTION', 1, 0, 1, ?, ?, 'PROCESSING', ?, ?, ?, ?)
                """, userId, UUID.randomUUID(), future, operationId, future, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO subscription_sync_receipts (user_id, environment, request_key, requested_generation, created_at, updated_at)
                VALUES (?, 'PRODUCTION', ?, 1, ?, ?)
                """, userId, "receipt-" + unique, SEEDED_AT, SEEDED_AT);
    }

    private static void seedAuth(JdbcTemplate jdbc, long userId, String unique) {
        jdbc.update("""
                INSERT INTO refresh_tokens (user_id, token_value, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?)
                """, userId, "refresh-" + unique, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO phone_verifications (user_id, phone, code, expires_at, created_at, updated_at)
                VALUES (?, '010-1234-5678', '123456', ?, ?, ?)
                """, userId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        // 철회 대상 토큰이다. 형식이 맞지 않아 복호화에 실패해도 관리자 대행 탈퇴는 진행한다.
        jdbc.update("""
                INSERT INTO apple_credentials (user_id, subject, encrypted_refresh_token, created_at, updated_at)
                VALUES (?, ?, 'not-a-ciphertext', ?, ?)
                """, userId, "apple-" + unique, SEEDED_AT, SEEDED_AT);
    }

    private static long seedRental(JdbcTemplate jdbc, long userId, long propertyId) {
        long roomId = id(jdbc, """
                INSERT INTO rooms (user_id, property_id, name, created_at, updated_at)
                VALUES (?, ?, '101', ?, ?) RETURNING room_id
                """, userId, propertyId, SEEDED_AT, SEEDED_AT);
        long parkingRoomId = id(jdbc, """
                INSERT INTO rooms (user_id, property_id, name, created_at, updated_at)
                VALUES (?, ?, NULL, ?, ?) RETURNING room_id
                """, userId, propertyId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO room_memos (user_id, room_id, content, created_at, updated_at) VALUES (?, ?, '메모', ?, ?)
                """, userId, roomId, SEEDED_AT, SEEDED_AT);
        long tenantId = tenant(jdbc, userId, propertyId, roomId, "ROOM", null, null);
        long parkingTenantId = tenant(jdbc, userId, propertyId, parkingRoomId, "PARKING", "12가3456", null);
        // 이미 삭제된 임차인의 활성 청구 정책도 탈퇴 범위다.
        long removedTenantId = tenant(jdbc, userId, propertyId, roomId, "ROOM", null, PREVIOUSLY_DELETED_AT);
        for (long id : new long[] {tenantId, parkingTenantId, removedTenantId}) {
            jdbc.update("""
                    INSERT INTO tenant_billing_policies (tenant_id, effective_from_month, rent_price, maintenance_fee,
                                                         payment_day, created_at, updated_at)
                    VALUES (?, DATE '2026-01-01', 500000, 50000, 5, ?, ?)
                    """, id, SEEDED_AT, SEEDED_AT);
        }
        jdbc.update("""
                INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount, maintenance_amount,
                                      payment_source, created_at, updated_at)
                VALUES (?, ?, DATE '2026-01-01', DATE '2026-01-05', 550000, 500000, 50000, 'MANUAL', ?, ?)
                """, userId, tenantId, SEEDED_AT, SEEDED_AT);
        // 이미 삭제된 납부는 삭제 시각을 그대로 둔다.
        jdbc.update("""
                INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount, maintenance_amount,
                                      payment_source, created_at, updated_at, deleted_at)
                VALUES (?, ?, DATE '2026-02-01', DATE '2026-02-05', 550000, 500000, 50000, 'MANUAL', ?, ?, ?)
                """, userId, tenantId, SEEDED_AT, SEEDED_AT, PREVIOUSLY_DELETED_AT);
        long recurringExpenseId = id(jdbc, """
                INSERT INTO expenses (is_recurring, user_id, property_id, room_id, amount, category, recurrence_frequency,
                                      recurrence_interval, recurrence_anchor_date, recurrence_effective_from,
                                      created_at, updated_at)
                VALUES (TRUE, ?, ?, ?, 10000, 'UTILITIES', 'MONTHLY', 1, DATE '2026-01-15', DATE '2026-01-15', ?, ?)
                RETURNING expense_id
                """, userId, propertyId, roomId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO expenses (is_recurring, user_id, property_id, amount, spent_at, category, created_at,
                                      updated_at)
                VALUES (FALSE, ?, ?, 20000, DATE '2026-01-20', 'CLEANING', ?, ?)
                """, userId, propertyId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO expense_exceptions (recurrence_root_id, scheduled_date, exception_type, created_at, updated_at)
                VALUES (?, DATE '2026-02-15', 'SKIP', ?, ?)
                """, recurringExpenseId, SEEDED_AT, SEEDED_AT);
        long alimtalkId = id(jdbc, """
                INSERT INTO alimtalks (user_id, recipient_type, recipient_id, type, trigger_source, billing_month,
                                       target_date, amount, created_at, updated_at)
                VALUES (?, 'TENANT', ?, 'DUE', 'SCHEDULED', DATE '2026-01-01', DATE '2026-01-05', 550000, ?, ?)
                RETURNING alimtalk_id
                """, userId, tenantId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO alimtalk_outbox (alimtalk_id, status, created_at, updated_at) VALUES (?, 'READY', ?, ?)
                """, alimtalkId, SEEDED_AT, SEEDED_AT);
        return tenantId;
    }

    private static long tenant(
            JdbcTemplate jdbc,
            long userId,
            long propertyId,
            long roomId,
            String contractType,
            String vehicle,
            LocalDateTime deletedAt) {
        return id(
                jdbc,
                """
                INSERT INTO tenants (user_id, property_id, room_id, contract_type, parking_enabled, vehicle_number, name,
                                     phone, rent_price, maintenance_fee, deposit_amount, payment_day, start_date,
                                     notify_enabled, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, '홍길동', '010-1234-5678', 500000, 50000, 10000000, 5, DATE '2026-01-01',
                        TRUE, ?, ?, ?)
                RETURNING tenant_id
                """,
                userId,
                propertyId,
                roomId,
                contractType,
                vehicle != null,
                vehicle,
                SEEDED_AT,
                SEEDED_AT,
                deletedAt);
    }

    private static void seedNotification(JdbcTemplate jdbc, long userId, long tenantId, String unique) {
        long notificationId = id(jdbc, """
                INSERT INTO notifications (user_id, tenant_id, title, content, type, target_date, sent_at, is_read,
                                           days_after_due_date, created_at, updated_at)
                VALUES (?, ?, '납부일 알림', 'content', 'DUE', DATE '2026-01-05', ?, FALSE, 0, ?, ?)
                RETURNING notification_id
                """, userId, tenantId, SEEDED_AT, SEEDED_AT, SEEDED_AT);
        long androidTokenId = id(jdbc, """
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at)
                VALUES (?, ?, 'ANDROID', TRUE, ?, ?) RETURNING fcm_token_id
                """, userId, "android-" + unique, SEEDED_AT, SEEDED_AT);
        // 삭제 표시된 토큰도 물리 삭제 대상이다.
        jdbc.update("""
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at,
                                        deleted_at)
                VALUES (?, ?, 'IOS', FALSE, ?, ?, ?)
                """, userId, "ios-" + unique, SEEDED_AT, SEEDED_AT, PREVIOUSLY_DELETED_AT);
        jdbc.update("""
                INSERT INTO notification_outbox (notification_id, user_id, fcm_token_id, token_value, status, attempts,
                                                 created_at, updated_at)
                VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?)
                """, notificationId, userId, androidTokenId, "android-" + unique, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO user_overdue_reminder_settings (user_id, days_after_due_date, enabled, created_at, updated_at)
                VALUES (?, 1, TRUE, ?, ?)
                """, userId, SEEDED_AT, SEEDED_AT);
    }

    private static void seedSms(JdbcTemplate jdbc, long userId, long tenantId, long propertyId) {
        long templateId = id(jdbc, """
                INSERT INTO sms_templates (user_id, name, body, created_at, updated_at)
                VALUES (?, '독촉', '납부 부탁드립니다', ?, ?) RETURNING sms_template_id
                """, userId, SEEDED_AT, SEEDED_AT);
        long historyId = id(jdbc, """
                INSERT INTO sms_histories (user_id, sms_template_id, title, body, created_at, updated_at)
                VALUES (?, ?, '독촉', '납부 부탁드립니다', ?, ?) RETURNING sms_history_id
                """, userId, templateId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO sms_recipients (sms_history_id, tenant_id, property_id, property_name, tenant_name, room_number,
                                            created_at, updated_at)
                VALUES (?, ?, ?, '행복빌라', '홍길동', '101', ?, ?)
                """, historyId, tenantId, propertyId, SEEDED_AT, SEEDED_AT);
    }

    private static void seedMaintenance(JdbcTemplate jdbc, long userId, long propertyId, String unique) {
        long requestId = id(jdbc, """
                INSERT INTO maintenance_requests (user_id, property_id, status, created_at, updated_at)
                VALUES (?, ?, 'COLLECTING', ?, ?) RETURNING request_id
                """, userId, propertyId, SEEDED_AT, SEEDED_AT);
        // 이미 삭제된 초안도 잠그고 최초 삭제 시각을 유지한다.
        jdbc.update("""
                INSERT INTO maintenance_requests (user_id, property_id, status, created_at, updated_at, deleted_at)
                VALUES (?, ?, 'DRAFT', ?, ?, ?)
                """, userId, propertyId, SEEDED_AT, SEEDED_AT, PREVIOUSLY_DELETED_AT);
        long vendorId = id(jdbc, """
                INSERT INTO maintenance_vendors (name, created_at, updated_at) VALUES ('수리업체', ?, ?) RETURNING vendor_id
                """, SEEDED_AT, SEEDED_AT);
        long quoteId = id(jdbc, """
                INSERT INTO maintenance_quotes (request_id, vendor_id, vendor_name_snapshot, created_at, updated_at)
                VALUES (?, ?, '수리업체', ?, ?) RETURNING quote_id
                """, requestId, vendorId, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO maintenance_quote_corrections (request_id, quote_id, revision, reason, before_response,
                                                           after_response, corrected_at, corrected_by_user_id,
                                                           created_at, updated_at)
                VALUES (?, ?, 1, '오타', '{}'::jsonb, '{}'::jsonb, ?, 1, ?, ?)
                """, requestId, quoteId, SEEDED_AT, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO maintenance_request_photos (request_id, user_id, storage_key, content_type, size_bytes, status,
                                                        created_at, updated_at)
                VALUES (?, ?, ?, 'image/jpeg', 100, 'READY', ?, ?)
                """, requestId, userId, "photos/" + unique + "/ready.jpg", SEEDED_AT, SEEDED_AT);
        // 이미 객체까지 지운 사진은 그대로 둔다.
        jdbc.update(
                """
                INSERT INTO maintenance_request_photos (request_id, user_id, storage_key, content_type, size_bytes, status,
                                                        created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, 'image/jpeg', 100, 'PURGED', ?, ?, ?)
                """,
                requestId,
                userId,
                "photos/" + unique + "/purged.jpg",
                SEEDED_AT,
                SEEDED_AT,
                PREVIOUSLY_DELETED_AT);
    }

    private static void seedContract(JdbcTemplate jdbc, long userId, long propertyId, long tenantId) {
        UUID jobId = UUID.randomUUID();
        UUID storedDocumentId = UUID.randomUUID();
        UUID workflowOnlyDocumentId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contract_uploads (job_public_id, user_id, property_id, status, expires_at, created_at,
                                               updated_at)
                VALUES (?, ?, ?, 'PROCESSING', ?, ?, ?)
                """, jobId, userId, propertyId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        int index = 0;
        for (UUID documentId : new UUID[] {storedDocumentId, workflowOnlyDocumentId}) {
            jdbc.update("""
                    INSERT INTO contract_documents (document_public_id, job_public_id, user_id, property_id,
                                                        document_index, analysis_status, decision_status, created_at,
                                                        updated_at)
                    VALUES (?, ?, ?, ?, ?, 'QUEUED', 'PENDING', ?, ?)
                    """, documentId, jobId, userId, propertyId, index++, SEEDED_AT, SEEDED_AT);
            jdbc.update(
                    """
                    INSERT INTO contract_sources (source_public_id, document_public_id, job_public_id, user_id,
                                                      source_index, status, object_key, checksum_sha256, content_type,
                                                      content_length, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 0, 'COMMITTED', ?, 'checksum', 'image/jpeg', 100, ?, ?)
                    """, UUID.randomUUID(), documentId, jobId, userId, "sources/" + documentId, SEEDED_AT, SEEDED_AT);
        }
        jdbc.update(
                """
                INSERT INTO contract_stored_documents (document_public_id, user_id, property_id, s3_prefix, status,
                                                           created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)
                """, storedDocumentId, userId, propertyId, "stored/" + storedDocumentId + "/", SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO contract_ocr_attempts (attempt_public_id, document_public_id, job_public_id, user_id, stage,
                                                   status, deadline_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'OCR', 'QUEUED', ?, ?, ?)
                """, attemptId, workflowOnlyDocumentId, jobId, userId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        jdbc.update(
                """
                INSERT INTO contract_storage_outbox (operation_key, operation_type, status, job_public_id,
                                                         document_public_id, payload_json, available_at, created_at,
                                                         updated_at)
                VALUES (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, ?, '{}', ?, ?, ?)
                """, "PROMOTE:SOURCES:" + storedDocumentId, jobId, storedDocumentId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        jdbc.update(
                """
                INSERT INTO contract_ocr_action_outbox (operation_key, operation_type, status, job_public_id,
                                                        document_public_id, attempt_public_id, payload_json,
                                                        available_at, created_at, updated_at)
                VALUES (?, 'AUTO_REGISTER', 'PENDING', ?, ?, ?, '{}', ?, ?, ?)
                """,
                "AUTO_REGISTER:" + attemptId,
                jobId,
                workflowOnlyDocumentId,
                attemptId,
                FAR_FUTURE,
                SEEDED_AT,
                SEEDED_AT);
        jdbc.update("""
                INSERT INTO contract_ocr_outbox (event_type, status, job_public_id, document_public_id, attempt_public_id,
                                                 payload_json, available_at, created_at, updated_at)
                VALUES ('ANALYZE_CONTRACT', 'PENDING', ?, ?, ?, '{}', ?, ?, ?)
                """, jobId, workflowOnlyDocumentId, attemptId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        jdbc.update("""
                INSERT INTO contract_idempotency_receipts (scope, user_id, resource_public_id, idempotency_key_hash,
                                                               payload_hash, expires_at, created_at, updated_at)
                VALUES ('CONTRACT_UPLOAD', ?, ?, ?, 'payload-hash', ?, ?, ?)
                """, userId, jobId, "key-" + jobId, FAR_FUTURE, SEEDED_AT, SEEDED_AT);
        jdbc.update(
                """
                INSERT INTO contract_tenant_registration_receipts (document_public_id, user_id, idempotency_key_hash,
                                                                       payload_hash, tenant_id, created_at, updated_at)
                VALUES (?, ?, ?, 'payload-hash', ?, ?, ?)
                """,
                storedDocumentId,
                userId,
                "key-" + storedDocumentId.toString().substring(0, 8),
                tenantId,
                SEEDED_AT,
                SEEDED_AT);
        OffsetDateTime requestedAt = OffsetDateTime.ofInstant(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        jdbc.update(
                """
                INSERT INTO contract_ocr_analyses (analysis_public_id, document_public_id, user_id, requested_by, status,
                                                   requested_at, deadline_at, source_payload_json, result_json,
                                                   created_at, updated_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', ?, ?, '{"phone":"01012345678"}', '{"name":"임차인"}', ?, ?)
                """,
                UUID.randomUUID(),
                storedDocumentId,
                userId,
                requestedAt,
                requestedAt.plusMinutes(5),
                SEEDED_AT,
                SEEDED_AT);
    }

    private static long id(JdbcTemplate jdbc, String sql, Object... args) {
        Long id = jdbc.queryForObject(sql, Long.class, args);
        if (id == null) {
            throw new IllegalStateException("생성한 행의 ID가 없습니다: " + sql);
        }
        return id;
    }
}
