package com.landy.core.rental.contract.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.fixture.ContractAnalysisRetentionTestFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.rental.contract.domain.event.ContractDocumentDeletedEvent;
import com.landy.core.rental.contract.infra.persistence.ContractAnalysisRetentionRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.AccountDeletionCoordinator;
import com.landy.core.user.implementation.UserWriter;

/** OCR 모듈·엔티티가 없는 core 클래스패스에서도 삭제 트랜잭션과 개인정보 정리가 함께 동작하는지 검증한다. */
@SpringJUnitConfig(ContractAnalysisDataLifecycleTest.TestConfig.class)
class ContractAnalysisDataLifecycleTest {

    private static final LocalDateTime ORIGINAL_UPDATED_AT = LocalDateTime.of(2026, 9, 1, 0, 0);
    private static final String SOURCE_PAYLOAD = "{\"phone\":\"01012345678\"}";
    private static final String RESULT = "{\"name\":\"임차인\"}";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private AccountDeletionCoordinator accountDeletionCoordinator;

    @Autowired
    private ContractAnalysisRetentionRepository contractAnalysisRetentionRepository;

    @Autowired
    private Clock clock;

    @BeforeEach
    void setUp() {
        ContractAnalysisRetentionTestFixture.createTable(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM contract_ocr_analyses");
        jdbcTemplate.update("DELETE FROM contract_analysis_owners");
        jdbcTemplate.update("DELETE FROM contract_analysis_documents");
        jdbcTemplate.update("DELETE FROM contract_documents");
    }

    @Test
    @DisplayName("OCR 모듈 없이 탈퇴자의 여러 분석을 정리하고 다른 사용자의 정보는 보존한다")
    void userDeletionErasesOnlyOwnedAnalyses() {
        UUID firstDocumentId = UUID.randomUUID();
        UUID secondDocumentId = UUID.randomUUID();
        UUID otherDocumentId = UUID.randomUUID();
        insertAnalysis(firstDocumentId, 7L);
        insertAnalysis(firstDocumentId, 7L);
        insertAnalysis(secondDocumentId, 7L);
        insertAnalysis(otherDocumentId, 8L);
        // 문서가 없는 분석도 회원별 소유 표식으로 정리한다.
        jdbcTemplate.update("DELETE FROM contract_documents WHERE document_public_id = ?", secondDocumentId);
        User user = UserFixture.builder().userId(7L).build();

        transactionTemplate.executeWithoutResult(status -> accountDeletionCoordinator.delete(user));

        assertErased(firstDocumentId, 2);
        assertErased(secondDocumentId, 1);
        assertUnchanged(otherDocumentId);
        assertThat(user.getDeletedAt()).isEqualTo(LocalDateTime.now(clock));
        assertThat(jdbcTemplate.queryForList("SELECT user_id FROM contract_analysis_owners", Long.class))
                .containsExactly(8L);
        assertThat(jdbcTemplate.queryForList("SELECT user_id FROM contract_analysis_documents", Long.class))
                .containsExactly(8L);
    }

    @Test
    @DisplayName("업무 문서가 없어도 문서별 표식으로 고아 분석을 지우고 반복 삭제의 최초 시각을 보존한다")
    void orphanDocumentDeletionErasesAnalysesWithoutWorkflowDocument() {
        UUID documentId = UUID.randomUUID();
        UUID otherDocumentId = UUID.randomUUID();
        insertAnalysis(documentId, 7L);
        insertAnalysis(otherDocumentId, 7L);
        jdbcTemplate.update("DELETE FROM contract_documents WHERE document_public_id = ?", documentId);

        transactionTemplate.executeWithoutResult(
                status -> eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId)));

        assertErased(documentId, 1);
        assertUnchanged(otherDocumentId);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM contract_analysis_documents WHERE document_public_id = ?",
                        Integer.class,
                        documentId))
                .isOne();
        transactionTemplate.executeWithoutResult(status -> contractAnalysisRetentionRepository.eraseForDocument(
                documentId, LocalDateTime.now(clock).plusDays(1)));
        assertErased(documentId, 1);
    }

    @Test
    @DisplayName("문서 삭제는 커밋 전에 모든 분석을 정리하고 반복 삭제는 최초 삭제 시각을 보존한다")
    void documentDeletionErasesBeforeCommitAndKeepsFirstDeletionTime() {
        UUID documentId = UUID.randomUUID();
        UUID otherDocumentId = UUID.randomUUID();
        insertAnalysis(documentId, 7L);
        insertAnalysis(documentId, 7L);
        insertAnalysis(otherDocumentId, 7L);

        transactionTemplate.executeWithoutResult(status -> {
            eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
            assertUnchanged(documentId);
        });

        assertErased(documentId, 2);
        assertUnchanged(otherDocumentId);
        LocalDateTime firstDeletedAt = LocalDateTime.now(clock);
        transactionTemplate.executeWithoutResult(
                status -> contractAnalysisRetentionRepository.eraseForDocument(documentId, firstDeletedAt.plusDays(1)));
        assertErased(documentId, 2);
    }

    @Test
    @DisplayName("문서 삭제 트랜잭션이 롤백되면 분석 개인정보도 보존한다")
    void documentDeletionRollbackPreservesAnalyses() {
        UUID documentId = UUID.randomUUID();
        insertAnalysis(documentId, 7L);

        transactionTemplate.executeWithoutResult(status -> {
            eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
            status.setRollbackOnly();
        });

        assertUnchanged(documentId);
    }

    @Test
    @DisplayName("탈퇴 정리 이후 실패하면 이미 실행한 분석 정리 쿼리도 롤백한다")
    void userDeletionRollbackRestoresAnalyses() {
        UUID documentId = UUID.randomUUID();
        insertAnalysis(documentId, 7L);
        User user = UserFixture.builder().userId(7L).build();

        transactionTemplate.executeWithoutResult(status -> {
            accountDeletionCoordinator.delete(user);
            assertErased(documentId, 1);
            status.setRollbackOnly();
        });

        assertUnchanged(documentId);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT user_id FROM contract_analysis_documents WHERE document_public_id = ?",
                        Long.class,
                        documentId))
                .isEqualTo(7L);
    }

    @Test
    @DisplayName("분석 이력이 없으면 탈퇴와 문서 삭제를 그대로 완료한다")
    void deletionWithoutAnalysesSucceeds() {
        User user = UserFixture.builder().userId(7L).build();
        UUID documentId = UUID.randomUUID();

        transactionTemplate.executeWithoutResult(status -> {
            accountDeletionCoordinator.delete(user);
            eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
        });

        Integer analysisCount =
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract_ocr_analyses", Integer.class);
        assertThat(analysisCount).isZero();
        assertThat(user.getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("일반 문서 삭제와 탈퇴는 OCR 테이블이 없어도 완료한다")
    void ordinaryDeletionDoesNotAccessOcrTables() {
        jdbcTemplate.execute("DROP TABLE contract_ocr_analyses");
        UUID documentId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO contract_documents (document_public_id) VALUES (?)", documentId);
        User user = UserFixture.builder().userId(7L).build();

        transactionTemplate.executeWithoutResult(status -> {
            accountDeletionCoordinator.delete(user);
            eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
        });

        assertThat(user.getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("다른 문서의 분석 이력이 있어도 일반 문서 삭제는 OCR 테이블에 접근하지 않는다")
    void ordinaryDocumentDeletionDoesNotReadOtherAnalysisHistory() {
        UUID analyzedDocumentId = UUID.randomUUID();
        UUID plainDocumentId = UUID.randomUUID();
        insertAnalysis(analyzedDocumentId, 7L);
        jdbcTemplate.update("INSERT INTO contract_documents (document_public_id) VALUES (?)", plainDocumentId);
        jdbcTemplate.execute("DROP TABLE contract_ocr_analyses");

        transactionTemplate.executeWithoutResult(
                status -> eventPublisher.publishEvent(new ContractDocumentDeletedEvent(plainDocumentId)));

        assertThat(jdbcTemplate.queryForList("SELECT document_public_id FROM contract_analysis_documents", UUID.class))
                .containsExactly(analyzedDocumentId);
    }

    @Test
    @DisplayName("정리 쿼리는 삭제 트랜잭션 밖에서 부분 확정되지 않는다")
    void retentionRequiresCallerTransaction() {
        UUID documentId = UUID.randomUUID();
        insertAnalysis(documentId, 7L);
        LocalDateTime deletedAt = LocalDateTime.now(clock);

        assertThatThrownBy(() -> contractAnalysisRetentionRepository.eraseForUser(7L, deletedAt))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertUnchanged(documentId);
    }

    private void insertAnalysis(UUID documentId, Long userId) {
        jdbcTemplate.update("""
                MERGE INTO contract_analysis_documents (document_public_id, user_id)
                KEY (document_public_id) VALUES (?, ?)
                """, documentId, userId);
        jdbcTemplate.update("""
                MERGE INTO contract_analysis_owners (user_id, has_optional_analysis)
                KEY (user_id) VALUES (?, TRUE)
                """, userId);
        jdbcTemplate.update("""
                MERGE INTO contract_documents (document_public_id, ocr_analysis_requested)
                KEY (document_public_id) VALUES (?, TRUE)
                """, documentId);
        jdbcTemplate.update("""
                INSERT INTO contract_ocr_analyses
                    (document_public_id, user_id, source_payload_json, result_json, updated_at)
                VALUES (?, ?, ?, ?, ?)
                """, documentId, userId, SOURCE_PAYLOAD, RESULT, ORIGINAL_UPDATED_AT);
    }

    private void assertErased(UUID documentId, int expectedCount) {
        List<Map<String, Object>> analyses = jdbcTemplate.queryForList("""
                SELECT source_payload_json, result_json, deleted_at, updated_at
                FROM contract_ocr_analyses WHERE document_public_id = ?
                """, documentId);
        assertThat(analyses).hasSize(expectedCount);
        for (Map<String, Object> analysis : analyses) {
            assertThat(analysis.get("source_payload_json")).isEqualTo("{}");
            assertThat(analysis.get("result_json")).isNull();
            assertThat(analysis.get("deleted_at")).isEqualTo(java.sql.Timestamp.valueOf(LocalDateTime.now(clock)));
            assertThat(analysis.get("updated_at")).isEqualTo(analysis.get("deleted_at"));
        }
    }

    private void assertUnchanged(UUID documentId) {
        List<Map<String, Object>> analyses = jdbcTemplate.queryForList("""
                SELECT source_payload_json, result_json, deleted_at, updated_at
                FROM contract_ocr_analyses WHERE document_public_id = ?
                """, documentId);
        assertThat(analyses).isNotEmpty();
        for (Map<String, Object> analysis : analyses) {
            assertThat(analysis.get("source_payload_json")).isEqualTo(SOURCE_PAYLOAD);
            assertThat(analysis.get("result_json")).isEqualTo(RESULT);
            assertThat(analysis.get("deleted_at")).isNull();
            assertThat(analysis.get("updated_at")).isEqualTo(java.sql.Timestamp.valueOf(ORIGINAL_UPDATED_AT));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({ContractAnalysisDataLifecycle.class, ContractAnalysisRetentionRepository.class})
    static class TestConfig {

        @Bean
        DataSource dataSource() {
            return new EmbeddedDatabaseBuilder()
                    .generateUniqueName(true)
                    .setType(EmbeddedDatabaseType.H2)
                    .build();
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-09-30T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        }

        @Bean
        AccountDeletionCoordinator accountDeletionCoordinator(List<UserDataLifecycle> userDataLifecycles, Clock clock) {
            UserWriter userWriter = new UserWriter(clock);
            return new AccountDeletionCoordinator(userDataLifecycles, userWriter);
        }
    }
}
