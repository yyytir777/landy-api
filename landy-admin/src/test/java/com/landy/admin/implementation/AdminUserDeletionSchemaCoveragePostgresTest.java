package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.application.AdminUserService;
import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.fixture.AdminUserOwnedDataSeed;
import com.landy.admin.infra.apple.AdminAppleTokenRevoker;

/**
 * 관리자 대행 탈퇴가 실제 Flyway 스키마의 사용자 소유 데이터를 빠짐없이 처리하는지 지킨다.
 *
 * <p>스키마의 모든 테이블은 아래 계획에 직접 소유·간접 소유·사용자 데이터 아님 중 하나로 분류돼 있어야 하고, {@code user_id} 또는
 * {@code account_id} 컬럼이 있는 테이블은 직접 소유 테이블이어야 하며, 다른 사용자를 가리키는 행위자 컬럼은 명시한 보존 목록과 같아야 한다. 그래서 사용자
 * 데이터를 담는 테이블이 새로 생기면 탈퇴 처리나 보존 결정을 계획에 넣기 전까지 이 테스트가 실패한다. 계획의 모든 소유 테이블에 행을
 * 심고 관리자 탈퇴를 실행해 테이블마다 정한 결과(삭제 표시·물리 삭제·보존·파일 정리 대기)가 나오는지, 다른 사용자의 행은 그대로인지
 * 확인한다. 사용자 경로 탈퇴와 같은 결과인지는 coreContractTest의 대조 테스트가 본다.
 *
 * <p>탈퇴는 롤백하는 트랜잭션 안에서 실행한다. 커밋 뒤 비동기 파일 회수가 행을 바꾸지 않게 해 결과를 결정적으로 읽기 위해서다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@RecordApplicationEvents
class AdminUserDeletionSchemaCoveragePostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final long ADMIN_ID = 0L;

    /** 사용자 데이터가 아닌 테이블이다. 관리자 설정·배치 메타데이터·공용 원장이라 탈퇴가 건드리지 않는다. */
    private static final Set<String> NOT_USER_DATA = Set.of(
            "flyway_schema_history",
            // 관리자 광고 연결은 임대인 탈퇴와 수명을 공유하지 않는다.
            "admin_google_ads_credentials",
            // V84 PostGIS가 관리하는 좌표계 사전이다.
            "spatial_ref_sys",
            "alimtalk_templates",
            "app_release_policies",
            "batch_schedules",
            "batch_job_execution",
            "batch_job_execution_context",
            "batch_job_execution_params",
            "batch_job_instance",
            "batch_step_execution",
            "batch_step_execution_context",
            "contract_capacity_gate",
            "translation_admission_lock",
            // 공용 업체 원장으로 보존한다.
            "maintenance_vendors");

    private static final Set<String> OWNER_COLUMNS = Set.of("user_id", "account_id");

    /** 다른 사용자(관리자 등 행위자)를 가리키는 컬럼이다. 소유가 아니므로 탈퇴가 지우지 않는다. */
    private static final Set<String> ACTOR_COLUMNS = Set.of(
            "contract_ocr_analyses.requested_by",
            "admin_google_ads_credentials.updated_by",
            "maintenance_quote_corrections.corrected_by_user_id",
            "maintenance_quotes.processing_updated_by_user_id",
            "maintenance_quotes.recorded_by_user_id",
            "maintenance_quotes.sent_by_user_id",
            "maintenance_requests.processing_updated_by_user_id",
            "subscription_grants.created_by_admin_id",
            "subscription_grants.revoked_by_admin_id");

    private static final String OWN_DOCUMENTS = """
            document_public_id IN (SELECT document_public_id FROM contract_documents WHERE user_id = :userId
                                   UNION SELECT document_public_id FROM contract_stored_documents WHERE user_id = :userId)
            """;

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ApplicationEvents applicationEvents;

    @MockitoBean
    private AdminAppleTokenRevoker appleTokenRevoker;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Test
    void everyTableIsClassifiedAndUserColumnsMatchThePlan() {
        Set<String> tables = new TreeSet<>(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
                """, String.class));
        Set<String> classified = new TreeSet<>(NOT_USER_DATA);
        plan(false).forEach(rule -> classified.add(rule.table()));
        assertThat(tables).as("탈퇴 계획에 분류되지 않은 테이블").isEqualTo(classified);

        List<Map<String, Object>> userColumns = jdbc.queryForList("""
                SELECT columns.table_name, columns.column_name FROM information_schema.columns columns
                JOIN information_schema.tables tables
                  ON tables.table_schema = columns.table_schema AND tables.table_name = columns.table_name
                WHERE columns.table_schema = current_schema() AND tables.table_type = 'BASE TABLE'
                  AND columns.data_type = 'bigint'
                  AND (columns.column_name IN ('user_id', 'account_id') OR columns.column_name LIKE '%\\_user\\_id'
                       OR columns.column_name LIKE '%\\_by' OR columns.column_name LIKE '%\\_admin\\_id')
                """);
        Set<String> ownerTables = userColumns.stream()
                .filter(column -> OWNER_COLUMNS.contains(column.get("column_name")))
                .map(column -> (String) column.get("table_name"))
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> directTables = plan(false).stream()
                .filter(rule -> rule.ownership() == Ownership.DIRECT)
                .map(Rule::table)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(ownerTables).as("사용자 식별자 컬럼을 가진 테이블은 직접 소유로 분류한다").isEqualTo(directTables);
        Set<String> actorColumns = userColumns.stream()
                .filter(column -> !OWNER_COLUMNS.contains(column.get("column_name")))
                .map(column -> column.get("table_name") + "." + column.get("column_name"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(actorColumns).as("행위자 컬럼은 보존 목록에 명시한다").isEqualTo(new TreeSet<>(ACTOR_COLUMNS));
    }

    @Test
    void deletionOfNonAppleUserAppliesThePlanToEveryOwnedTableAndLeavesOthersAlone() {
        long userId = AdminUserOwnedDataSeed.seed(jdbc, "KAKAO");
        long otherUserId = AdminUserOwnedDataSeed.seed(jdbc, "KAKAO");

        assertDeletionFollowsPlan(userId, otherUserId, false);
    }

    @Test
    void deletionOfAppleUserAlsoRemovesTheCredentialRow() {
        long userId = AdminUserOwnedDataSeed.seed(jdbc, "APPLE");
        long otherUserId = AdminUserOwnedDataSeed.seed(jdbc, "APPLE");

        assertDeletionFollowsPlan(userId, otherUserId, true);
    }

    private void assertDeletionFollowsPlan(long userId, long otherUserId, boolean apple) {
        List<Rule> plan = plan(apple);
        Map<String, List<Map<String, Object>>> before = snapshot(plan, userId);
        Map<String, List<Map<String, Object>>> otherBefore = snapshot(plan, otherUserId);
        plan.forEach(rule -> assertThat(before.get(rule.table()))
                .as("%s에 심은 행", rule.table())
                .isNotEmpty());
        applicationEvents.clear();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            LocalDateTime start = LocalDateTime.now(SEOUL).minusSeconds(1);
            adminUserService.deleteUser(ADMIN_ID, userId);
            entityManager.flush();
            LocalDateTime end = LocalDateTime.now(SEOUL).plusSeconds(1);

            Map<String, List<Map<String, Object>>> after = snapshot(plan, userId);
            for (Rule rule : plan) {
                rule.outcome().verify(rule.table(), before.get(rule.table()), after.get(rule.table()), start, end);
            }
            assertThat(snapshot(plan, otherUserId)).as("다른 사용자의 행").isEqualTo(otherBefore);
            assertPurgeQueuedForEveryDocument(userId);
            status.setRollbackOnly();
        });

        // 삭제 표시된 토큰을 포함해 읽은 토큰마다 구독 해제 신호를 남긴다. 플랫폼 판정은 받는 쪽이 한다.
        assertThat(applicationEvents.stream(AdminFcmTokenDeactivatedEvent.class))
                .extracting(AdminFcmTokenDeactivatedEvent::platform)
                .containsExactlyInAnyOrder(AdminPlatform.ANDROID, AdminPlatform.IOS);
    }

    private void assertPurgeQueuedForEveryDocument(long userId) {
        List<Map<String, Object>> purges =
                jdbc.queryForList(("""
                SELECT document_public_id, status, attempt_public_id FROM contract_storage_outbox
                WHERE operation_type = 'PURGE_PREFIX' AND deleted_at IS NULL AND
                """ + OWN_DOCUMENTS).replace(":userId", Long.toString(userId)));
        List<Object> documents = jdbc.queryForList(
                "SELECT document_public_id FROM contract_documents WHERE user_id = ?", Object.class, userId);
        assertThat(purges)
                .extracting(
                        row -> row.get("document_public_id"),
                        row -> row.get("status"),
                        row -> row.get("attempt_public_id"))
                .containsExactlyInAnyOrderElementsOf(
                        documents.stream().map(id -> tuple(id, "PENDING", null)).toList());
    }

    private Map<String, List<Map<String, Object>>> snapshot(List<Rule> plan, long userId) {
        return plan.stream()
                .collect(Collectors.toMap(
                        Rule::table,
                        rule -> jdbc.queryForList("SELECT * FROM " + rule.table() + " WHERE "
                                + rule.owner().replace(":userId", Long.toString(userId)) + " ORDER BY 1")));
    }

    /** 테이블마다 소유 판정과 탈퇴 결과다. 사용자 탈퇴 정책과 같고, 새 테이블은 여기에 추가해야 한다. */
    private static List<Rule> plan(boolean apple) {
        List<Rule> rules = new ArrayList<>();
        Stream.of(
                        "users",
                        "refresh_tokens",
                        "phone_verifications",
                        "properties",
                        "management_contacts",
                        "rooms",
                        "room_memos",
                        "tenants",
                        "payments",
                        "expenses",
                        "alimtalks",
                        "notifications",
                        "notification_outbox",
                        "user_overdue_reminder_settings",
                        "sms_templates",
                        "sms_histories",
                        "maintenance_requests",
                        "contract_sources",
                        "contract_ocr_attempts",
                        "contract_idempotency_receipts",
                        "contract_tenant_registration_receipts")
                .forEach(table -> rules.add(Rule.direct(table, Outcome.SOFT_DELETED)));
        rules.add(Rule.direct("apple_credentials", apple ? Outcome.HARD_DELETED : Outcome.SOFT_DELETED));
        rules.add(Rule.direct("contract_uploads", Outcome.SOFT_DELETED_WITH_NEW_VERSION));
        rules.add(Rule.direct("contract_documents", Outcome.SOFT_DELETED_WITH_NEW_VERSION));
        rules.add(Rule.direct("contract_ocr_analyses", Outcome.PAYLOAD_ERASED));
        rules.add(Rule.direct("contract_stored_documents", Outcome.DELETING_UNTIL_PURGED));
        rules.add(Rule.direct("fcm_tokens", Outcome.HARD_DELETED));
        rules.add(Rule.direct("contract_analysis_owners", Outcome.HARD_DELETED));
        rules.add(Rule.direct("contract_analysis_documents", Outcome.HARD_DELETED));
        rules.add(Rule.direct("maintenance_request_photos", Outcome.PURGE_PENDING));
        rules.add(Rule.direct("translation_provider_call", "account_id", Outcome.PRESERVED));
        rules.add(Rule.direct("usage_allowances", Outcome.USAGE_RESERVATIONS_RETURNED));
        rules.add(Rule.direct("usage_reservations", Outcome.USAGE_SETTLED_FOR_WITHDRAWAL));
        rules.add(Rule.direct("subscription_grants", Outcome.SUBSCRIPTION_SOFT_DELETED));
        rules.add(Rule.direct("store_subscriptions", Outcome.SOFT_DELETED));
        rules.add(Rule.direct("subscription_sync_requests", Outcome.SUBSCRIPTION_STOPPED));
        rules.add(Rule.direct("subscription_sync_receipts", Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "revenuecat_webhook_events",
                "CONCAT(',', target_user_ids, ',') LIKE '%,:userId,%'",
                Outcome.WEBHOOK_REDACTED));
        // 명시 복원 시 소유권을 확인할 최소 연결이다. 탈퇴자가 포함돼도 새 활성 owner로 이전할 수 있다.
        rules.add(Rule.indirect(
                "subscription_ownership_operations",
                "CONCAT(',', member_user_ids, ',') LIKE '%,:userId,%'",
                Outcome.PRESERVED));

        rules.add(Rule.direct("legacy_feedbacks", Outcome.PRESERVED));
        rules.add(Rule.direct("contract_registration_cancel_feedbacks", Outcome.PRESERVED));
        rules.add(Rule.indirect(
                "management_contact_properties",
                "management_contact_id IN (SELECT management_contact_id FROM management_contacts WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "tenant_billing_policies",
                "tenant_id IN (SELECT tenant_id FROM tenants WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "expense_exceptions",
                "recurrence_root_id IN (SELECT expense_id FROM expenses WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "alimtalk_outbox",
                "alimtalk_id IN (SELECT alimtalk_id FROM alimtalks WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "sms_recipients",
                "sms_history_id IN (SELECT sms_history_id FROM sms_histories WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "maintenance_quotes",
                "request_id IN (SELECT request_id FROM maintenance_requests WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect(
                "maintenance_quote_corrections",
                "request_id IN (SELECT request_id FROM maintenance_requests WHERE user_id = :userId)",
                Outcome.SOFT_DELETED));
        rules.add(Rule.indirect("contract_ocr_action_outbox", OWN_DOCUMENTS, Outcome.SOFT_DELETED));
        rules.add(Rule.indirect("contract_ocr_outbox", OWN_DOCUMENTS, Outcome.SOFT_DELETED));
        // 승격 작업은 중단하고 파일 삭제 작업은 남긴다(새 purge 행은 별도로 확인한다).
        rules.add(Rule.indirect(
                "contract_storage_outbox",
                OWN_DOCUMENTS + " AND operation_type = 'PROMOTE_ARTIFACTS'",
                Outcome.SOFT_DELETED));
        return rules;
    }

    private enum Ownership {
        DIRECT,
        INDIRECT
    }

    private record Rule(String table, Ownership ownership, String owner, Outcome outcome) {

        static Rule direct(String table, Outcome outcome) {
            return direct(table, "user_id", outcome);
        }

        static Rule direct(String table, String column, Outcome outcome) {
            return new Rule(table, Ownership.DIRECT, column + " = :userId", outcome);
        }

        static Rule indirect(String table, String owner, Outcome outcome) {
            return new Rule(table, Ownership.INDIRECT, owner, outcome);
        }
    }

    /** 탈퇴 뒤 소유 행의 기대 상태다. */
    private enum Outcome {
        SUBSCRIPTION_SOFT_DELETED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertSoftDeleted(table, before, after, start, end);
                Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
                assertThat(after).allSatisfy(row -> {
                    Map<String, Object> old = previous.get(id(row));
                    // 탈퇴는 접근을 soft delete로 막고 운영 발급·회수 감사는 nullable 값까지 그대로 보존한다.
                    for (String column : List.of(
                            "entitlement_key",
                            "starts_at",
                            "expires_at",
                            "permanent",
                            "created_by_kind",
                            "created_by_admin_id",
                            "created_by_operator",
                            "reason",
                            "request_key",
                            "created_at",
                            "revoked_at",
                            "revoked_by_admin_id",
                            "revoke_reason")) {
                        assertThat(row.get(column)).as("grant.%s 원본 감사", column).isEqualTo(old.get(column));
                    }
                });
            }
        },
        SUBSCRIPTION_STOPPED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertSoftDeleted(table, before, after, start, end);
                assertThat(after).allSatisfy(row -> {
                    assertThat(row.get("state")).isEqualTo("STOPPED");
                    assertThat(row.get("claim_token")).isNull();
                    assertThat(row.get("claimed_generation")).isNull();
                    assertThat(row.get("lease_until")).isNull();
                    assertThat(row.get("group_operation_id")).isNull();
                });
            }
        },
        WEBHOOK_REDACTED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
                assertThat(after).hasSameSizeAs(before).allSatisfy(row -> {
                    assertThat(row.get("raw_payload")).isNull();
                    assertThat(row.get("payload_hash"))
                            .isEqualTo(previous.get(id(row)).get("payload_hash"));
                    assertThat(row.get("event_id"))
                            .isEqualTo(previous.get(id(row)).get("event_id"));
                    assertThat(row.get("deleted_at"))
                            .isEqualTo(previous.get(id(row)).get("deleted_at"));
                });
            }
        },
        /**
         * 탈퇴가 취소한 업무(제출 전 알림톡·검수 전 문서)의 예약은 반환으로 종결하고, 이미 종결한 예약은 그대로 둔다. 제출된
         * 알림톡은 소비로 종결하지만 이 씨앗의 알림톡 예약은 발송 시도가 없는 업무 참조라 반환이다.
         */
        USAGE_SETTLED_FOR_WITHDRAWAL {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
                assertThat(after).as("%s 행 수", table).hasSameSizeAs(before).allSatisfy(row -> {
                    Map<String, Object> old = previous.get(id(row));
                    if (!"RESERVED".equals(old.get("status"))) {
                        assertThat(row).as("%s 종결된 예약 보존", table).isEqualTo(old);
                        return;
                    }
                    assertThat(row.get("status")).as("%s 탈퇴 정산", table).isEqualTo("RELEASED");
                    assertThat(row.get("settled_at")).as("%s 정산 시각", table).isNotNull();
                    assertThat(row.get("deleted_at")).as("%s 삭제 표시 없음", table).isNull();
                    assertThat(((Timestamp) row.get("updated_at")).toLocalDateTime())
                            .as("%s 갱신 시각", table)
                            .isBetween(start, end);
                    for (String column : List.of("user_id", "feature", "resource_key", "unlimited", "created_at")) {
                        assertThat(row.get(column))
                                .as("%s.%s 원본", table, column)
                                .isEqualTo(old.get(column));
                    }
                });
            }
        },
        /** 반환된 예약만큼 예약 수량이 잔액으로 돌아가며 행은 재가입 이어받기를 위해 보존한다. */
        USAGE_RESERVATIONS_RETURNED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
                assertThat(after).as("%s 행 수", table).hasSameSizeAs(before).allSatisfy(row -> {
                    Map<String, Object> old = previous.get(id(row));
                    assertThat(((Number) row.get("alimtalk_reserved")).intValue())
                            .as("%s 알림톡 예약", table)
                            .isZero();
                    assertThat(((Number) row.get("contract_reserved")).intValue())
                            .as("%s 계약서 예약", table)
                            .isZero();
                    assertThat(((Number) row.get("alimtalk_remaining")).intValue())
                            .as("%s 알림톡 잔액", table)
                            .isEqualTo(((Number) old.get("alimtalk_remaining")).intValue()
                                    + ((Number) old.get("alimtalk_reserved")).intValue());
                    assertThat(((Number) row.get("contract_remaining")).intValue())
                            .as("%s 계약서 잔액", table)
                            .isEqualTo(((Number) old.get("contract_remaining")).intValue()
                                    + ((Number) old.get("contract_reserved")).intValue());
                    assertThat(row.get("deleted_at")).as("%s 삭제 표시 없음", table).isNull();
                    assertThat(((Timestamp) row.get("updated_at")).toLocalDateTime())
                            .as("%s 갱신 시각", table)
                            .isBetween(start, end);
                });
            }
        },
        /** 활성 행은 탈퇴 시각으로 삭제 표시하고, 이미 삭제된 행의 최초 삭제 시각은 그대로 둔다. */
        SOFT_DELETED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertSoftDeleted(table, before, after, start, end);
            }
        },
        /** 삭제 표시와 함께 버전을 올려 이전 상태의 후속 쓰기를 막는다. */
        SOFT_DELETED_WITH_NEW_VERSION {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertSoftDeleted(table, before, after, start, end);
                Map<Object, Object> versions = byId(before, row -> row.get("row_version"));
                assertThat(after)
                        .as("%s 버전", table)
                        .allSatisfy(row -> assertThat(((Number) row.get("row_version")).longValue())
                                .isEqualTo(((Number) versions.get(id(row))).longValue() + 1));
            }
        },
        /** 분석 이력은 삭제 표시하고 제안값·원본 메타데이터를 비운다. */
        PAYLOAD_ERASED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertSoftDeleted(table, before, after, start, end);
                assertThat(after).as("%s 개인정보", table).allSatisfy(row -> {
                    assertThat(row.get("result_json")).isNull();
                    assertThat(row.get("source_payload_json")).isEqualTo("{}");
                });
            }
        },
        /** 보관 문서는 파일 삭제가 끝날 때까지 활성인 채 DELETING으로 남는다. */
        DELETING_UNTIL_PURGED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertThat(after).as("%s", table).hasSameSizeAs(before).allSatisfy(row -> {
                    assertThat(row.get("status")).isEqualTo("DELETING");
                    assertThat(row.get("deleted_at")).isNull();
                });
            }
        },
        /** 사진은 PURGED가 아니면 삭제 표시와 함께 파일 정리 대기로 바꾸고 최초 삭제 시각은 유지한다. */
        PURGE_PENDING {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
                assertThat(after).as("%s", table).hasSameSizeAs(before).allSatisfy(row -> {
                    Map<String, Object> old = previous.get(id(row));
                    if ("PURGED".equals(old.get("status"))) {
                        assertThat(row).isEqualTo(old);
                        return;
                    }
                    assertThat(row.get("status")).isEqualTo("PURGE_PENDING");
                    assertThat(row.get("deleted_at")).isNotNull();
                });
            }
        },
        HARD_DELETED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertThat(after).as("%s 물리 삭제", table).isEmpty();
            }
        },
        PRESERVED {
            @Override
            void verify(
                    String table,
                    List<Map<String, Object>> before,
                    List<Map<String, Object>> after,
                    LocalDateTime start,
                    LocalDateTime end) {
                assertThat(after).as("%s 보존", table).isEqualTo(before);
            }
        };

        abstract void verify(
                String table,
                List<Map<String, Object>> before,
                List<Map<String, Object>> after,
                LocalDateTime start,
                LocalDateTime end);

        private static void assertSoftDeleted(
                String table,
                List<Map<String, Object>> before,
                List<Map<String, Object>> after,
                LocalDateTime start,
                LocalDateTime end) {
            Map<Object, Map<String, Object>> previous = byId(before, Function.identity());
            assertThat(after).as("%s", table).hasSameSizeAs(before).allSatisfy(row -> {
                Map<String, Object> old = previous.get(id(row));
                if (old.get("deleted_at") != null) {
                    // 이미 삭제된 행의 최초 삭제 시각은 바꾸지 않는다.
                    assertThat(row.get("deleted_at")).as("%s 최초 삭제 시각", table).isEqualTo(old.get("deleted_at"));
                    return;
                }
                // 삭제 시각은 Asia/Seoul Clock 기준 탈퇴 시각이다.
                assertThat(((Timestamp) row.get("deleted_at")).toLocalDateTime())
                        .as("%s 삭제 시각", table)
                        .isBetween(start, end);
                assertThat(((Timestamp) row.get("updated_at")).toLocalDateTime())
                        .as("%s 갱신 시각", table)
                        .isBetween(start, end);
            });
        }

        private static <T> Map<Object, T> byId(List<Map<String, Object>> rows, Function<Map<String, Object>, T> value) {
            return rows.stream().collect(Collectors.toMap(Outcome::id, value));
        }

        /** 각 테이블의 첫 컬럼은 식별자다. */
        private static Object id(Map<String, Object> row) {
            return row.values().iterator().next();
        }
    }
}
