package com.landy.core.rental.contract.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;

/**
 * 롤링 배포 중 구버전이 활성화 없이 성공 처리한 수동 검수 보존 작업을 실제 PostgreSQL 스키마에서 다시 여는지,
 * 공용 선점이 contract-ocr 소유의 이전 attempt 보존 작업을 건드리지 않는지 확인한다.
 */
@Testcontainers(disabledWithoutDocker = true)
class ContractStorageOutboxReopenPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 1, 9, 0);
    // 업무 시각은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 KST 시각이라 같은 순간이어도 값이 다르다.
    private static final LocalDateTime AUDIT_NOW = NOW.plusHours(9);

    private static SessionFactory factory;

    @BeforeAll
    static void migrate() {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        factory = sessionFactory();
    }

    @AfterAll
    static void closeSessionFactory() {
        if (factory != null) factory.close();
    }

    @BeforeEach
    void clean() {
        factory.inTransaction(session -> session.createNativeMutationQuery(
                        "truncate table contract_storage_outbox, contract_stored_documents restart" + " identity")
                .executeUpdate());
    }

    @Test
    @DisplayName("현재 draft의 수동 보존 작업이 성공으로 끝났는데 문서가 STORING이면 다시 실행 가능하게 연다")
    void reopensOnlyTheCurrentDraftPromotionLeftStoring() {
        UUID storing = UUID.randomUUID();
        UUID active = UUID.randomUUID();
        UUID newerDraft = UUID.randomUUID();
        factory.inTransaction(session -> {
            storedDocument(session, storing, "STORING", 1, "current");
            promotion(session, storing, 1, "current", null, "SUCCEEDED");
            storedDocument(session, active, "ACTIVE", 1, "current");
            promotion(session, active, 1, "current", null, "SUCCEEDED");
            // 더 최신 draft가 준비 중이면 이전 revision의 성공 작업은 다시 열지 않는다.
            storedDocument(session, newerDraft, "STORING", 2, "newer");
            promotion(session, newerDraft, 1, "older", null, "SUCCEEDED");
            // 분석 attempt의 보존 작업은 attempt 기준으로 활성화되므로 대상이 아니다.
            promotion(session, storing, 1, "attempt", UUID.randomUUID(), "SUCCEEDED");
        });

        int reopened = factory.fromTransaction(session -> new JpaRepositoryFactory(session)
                .getRepository(ContractStorageOutboxRepository.class)
                .reopenManualPromotionsLeftStoring(NOW.plusMinutes(1), AUDIT_NOW));

        assertThat(reopened).isEqualTo(1);
        assertThat(status(factory, "PROMOTE:DRAFT:" + storing + ":1:current")).isEqualTo("FAILED");
        assertThat(timestamps(factory, "PROMOTE:DRAFT:" + storing + ":1:current"))
                .containsExactly(NOW.plusMinutes(1), AUDIT_NOW);
        assertThat(status(factory, "PROMOTE:DRAFT:" + active + ":1:current")).isEqualTo("SUCCEEDED");
        assertThat(status(factory, "PROMOTE:DRAFT:" + newerDraft + ":1:older")).isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("공용 선점과 방치 회수는 이전 worker attempt의 보존 작업을 선점하지 않는다")
    void sharedClaimSkipsAttemptPromotions() {
        UUID ready = UUID.randomUUID();
        UUID stale = UUID.randomUUID();
        UUID attemptReady = UUID.randomUUID();
        UUID attemptStale = UUID.randomUUID();
        factory.inTransaction(session -> {
            promotion(session, ready, 1, "ready", null, "PENDING");
            promotion(session, UUID.randomUUID(), 1, "attempt", attemptReady, "PENDING");
            promotion(session, stale, 1, "stale", null, "PROCESSING");
            promotion(session, UUID.randomUUID(), 1, "attempt", attemptStale, "PROCESSING");
            session.createNativeMutationQuery("update contract_storage_outbox set last_attempted_at = :before")
                    .setParameter("before", NOW.minusHours(1))
                    .executeUpdate();
        });

        int recovered = factory.fromTransaction(
                session -> repository(session).recoverStaleProcessing(AUDIT_NOW, NOW, NOW.minusMinutes(15)));
        List<String> claimed = factory.fromTransaction(
                session -> repository(session).findReadyForUpdate(NOW, PageRequest.of(0, 10)).stream()
                        .map(ContractStorageOutboxEvent::getOperationKey)
                        .toList());

        assertThat(recovered).isOne();
        assertThat(claimed)
                .containsExactlyInAnyOrder(
                        "PROMOTE:DRAFT:" + ready + ":1:ready", "PROMOTE:DRAFT:" + stale + ":1:stale");
        assertThat(timestamps(factory, "PROMOTE:DRAFT:" + stale + ":1:stale")).containsExactly(NOW, AUDIT_NOW);
        assertThat(status(factory, "PROMOTE:" + attemptStale)).isEqualTo("PROCESSING");
        assertThat(status(factory, "PROMOTE:" + attemptReady)).isEqualTo("PENDING");
    }

    private static ContractStorageOutboxRepository repository(Session session) {
        return new JpaRepositoryFactory(session).getRepository(ContractStorageOutboxRepository.class);
    }

    private static void storedDocument(Session session, UUID documentId, String status, int revision, String checksum) {
        session.createNativeMutationQuery("""
                        insert into contract_stored_documents
                            (document_public_id, user_id, property_id, s3_prefix, status,
                             draft_key, draft_version_id, draft_checksum_sha256, draft_revision, created_at, updated_at)
                        values (:documentId, 1, 1, 'prefix', :status, 'draft.json', 'v1', :checksum, :revision, :now, :now)
                        """)
                .setParameter("documentId", documentId)
                .setParameter("status", status)
                .setParameter("checksum", checksum)
                .setParameter("revision", revision)
                .setParameter("now", NOW)
                .executeUpdate();
    }

    private static void promotion(
            Session session, UUID documentId, int revision, String checksum, UUID attemptId, String status) {
        String operationKey = attemptId == null
                ? "PROMOTE:DRAFT:" + documentId + ":" + revision + ":" + checksum
                : "PROMOTE:" + attemptId;
        session.createNativeMutationQuery("""
                        insert into contract_storage_outbox
                            (operation_key, operation_type, status, document_public_id, attempt_public_id,
                             payload_json, available_at, created_at, updated_at)
                        values (:operationKey, 'PROMOTE_ARTIFACTS', :status, :documentId, :attemptId, '{}', :now, :now, :now)
                        """)
                .setParameter("operationKey", operationKey)
                .setParameter("status", status)
                .setParameter("documentId", documentId)
                .setParameter("attemptId", attemptId, UUID.class)
                .setParameter("now", NOW)
                .executeUpdate();
    }

    private static String status(SessionFactory factory, String operationKey) {
        return factory.fromTransaction(session -> session.createNativeQuery(
                        "select status from contract_storage_outbox where operation_key = :operationKey", String.class)
                .setParameter("operationKey", operationKey)
                .getSingleResult());
    }

    /** 재시도 가능 시각(UTC)과 갱신 시각(KST 감사)을 차례로 읽는다. */
    private static List<LocalDateTime> timestamps(SessionFactory factory, String operationKey) {
        Object[] row = factory.fromTransaction(session -> session.createNativeQuery(
                        "select available_at, updated_at from contract_storage_outbox"
                                + " where operation_key = :operationKey",
                        Object[].class)
                .setParameter("operationKey", operationKey)
                .getSingleResult());
        return List.of(toLocalDateTime(row[0]), toLocalDateTime(row[1]));
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        return value instanceof java.sql.Timestamp timestamp ? timestamp.toLocalDateTime() : (LocalDateTime) value;
    }

    private static SessionFactory sessionFactory() {
        return new Configuration()
                .addAnnotatedClass(ContractStorageOutboxEvent.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory();
    }
}
