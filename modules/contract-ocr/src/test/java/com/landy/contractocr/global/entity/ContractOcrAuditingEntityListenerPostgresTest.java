package com.landy.contractocr.global.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.contractocr.domain.entity.ContractOcrAnalysis;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.fixture.ContractOcrSharedPostgres;
import com.landy.contractocr.global.config.ContractOcrClockConfig;

/**
 * Hibernate가 Spring 빈 컨테이너로 만든 감사 리스너가 기본 후보가 아닌 contract-ocr Clock을 주입받아, 실제 PostgreSQL 스키마
 * (ddl validate)에서 저장과 변경 SQL에 그 시각을 넣는지 확인한다. 기반 엔티티 상속({@code @DynamicUpdate} 포함)과 사용자 경로가 만든
 * 행의 일부 컬럼 매핑(직접 구현) 경로를 모두 본다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrAuditingEntityListenerPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:contract-ocr-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.open-in-view=false"
        })
class ContractOcrAuditingEntityListenerPostgresTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 10, 1, 9, 0);
    private static final LocalDateTime UPDATED = CREATED.plusHours(2);

    static final ContractOcrSharedPostgres.Database POSTGRES = ContractOcrSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private SettableClock clock;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void baseEntityReceivesPersistAndUpdateTimesFromContractOcrClock() {
        clock.set(CREATED);
        Instant requestedAt = CREATED.atZone(SEOUL).toInstant();
        Long analysisId = transaction.execute(status -> {
            ContractOcrAnalysis analysis = ContractOcrAnalysis.queued(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    7L,
                    1L,
                    "{}",
                    requestedAt,
                    requestedAt.plus(Duration.ofMinutes(5)));
            entityManager.persist(analysis);
            return analysis.getContractOcrAnalysisId();
        });
        assertThat(auditColumns("contract_ocr_analyses", "contract_ocr_analysis_id", analysisId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(CREATED));
        clock.set(UPDATED);

        transaction.executeWithoutResult(status ->
                entityManager.find(ContractOcrAnalysis.class, analysisId).failDispatch(requestedAt));

        assertThat(auditColumns("contract_ocr_analyses", "contract_ocr_analysis_id", analysisId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(UPDATED));
    }

    @Test
    void dynamicUpdateOfBaseEntityWritesContractOcrClockTime() {
        clock.set(CREATED);
        Instant now = CREATED.atZone(SEOUL).toInstant();
        Long eventId = transaction.execute(status -> {
            ContractOcrStorageOutboxEvent event = ContractOcrStorageOutboxEvent.promoteAttempt(
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}", now);
            entityManager.persist(event);
            return event.getContractStorageOutboxId();
        });
        assertThat(auditColumns("contract_storage_outbox", "contract_ocr_storage_outbox_id", eventId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(CREATED));
        clock.set(UPDATED);

        transaction.executeWithoutResult(status ->
                entityManager.find(ContractOcrStorageOutboxEvent.class, eventId).claim(now));

        assertThat(auditColumns("contract_storage_outbox", "contract_ocr_storage_outbox_id", eventId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(UPDATED));
    }

    @Test
    void partialMappingOfUserPathRowOnlyMovesUpdatedAtAndVersion() {
        UUID documentId = UUID.randomUUID();
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, 7, 11, 0, 'REVIEW_REQUIRED', 'PENDING', 0, 0, 0, ?, ?)
                """, documentId, UUID.randomUUID(), CREATED, CREATED);
        clock.set(UPDATED);

        transaction.executeWithoutResult(status -> entityManager
                .createQuery(
                        "select document from ContractOcrDocument document where document.documentPublicId = :id",
                        ContractOcrDocument.class)
                .setParameter("id", documentId)
                .getSingleResult()
                .markStoredActive());

        assertThat(jdbc.queryForMap(
                        "select created_at, updated_at, row_version, stored_document_status from contract_documents"
                                + " where document_public_id = ?",
                        documentId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(UPDATED))
                .containsEntry("row_version", 1L)
                .containsEntry("stored_document_status", "ACTIVE");
    }

    private Map<String, Object> auditColumns(String table, String idColumn, Long id) {
        return jdbc.queryForMap("select created_at, updated_at from " + table + " where " + idColumn + " = ?", id);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = ContractOcrAnalysis.class)
    static class TestApplication {

        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        SettableClock contractOcrClock() {
            return new SettableClock();
        }
    }

    /** 저장과 변경 사이에 contract-ocr 시각을 바꿔 두 감사 시각을 구분한다. */
    static final class SettableClock extends Clock {

        private volatile Instant instant = CREATED.atZone(SEOUL).toInstant();

        void set(LocalDateTime time) {
            instant = time.atZone(SEOUL).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
