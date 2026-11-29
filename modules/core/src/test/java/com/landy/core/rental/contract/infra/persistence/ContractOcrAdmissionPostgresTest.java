package com.landy.core.rental.contract.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.rental.contract.application.ContractDocumentService;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.implementation.ContractAdmissionChecker;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractIdempotencyReceiptStore;
import com.landy.core.rental.contract.implementation.ContractJobReconciler;
import com.landy.core.rental.contract.implementation.ContractMetrics;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractWorkflowMapper;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * 접수 한도와 재시도 정원 쿼리를 실제 JPQL·native SQL·DB 잠금·재시도 트랜잭션에 연결해 검증한다.
 * 이전 worker attempt의 만료 선점 쿼리는 contract-ocr가 검증한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrAdmissionPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.open-in-view=false",
            "contract-ocr.admission.open=true",
            "contract-ocr.admission.max-active-documents=1"
        })
class ContractOcrAdmissionPostgresTest {

    // 이 테스트는 전역 검수 정원·재시도만 검증한다. 계정 횟수의 실제 PostgreSQL 경합은 ContractWorkflowPersistenceIntegrationTest가 소유한다.
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.usage.implementation.UsageAllowanceManager usageAllowanceManager;

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private ContractDocumentRepository documents;

    @Autowired
    private ContractJobRepository jobs;

    @Autowired
    private ContractIdempotencyReceiptRepository receipts;

    @Autowired
    private ContractAdmissionChecker admission;

    @Autowired
    private ContractDocumentService retries;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.rental.contract.implementation.ContractDraftInspection draftInspection;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.rental.contract.implementation.ContractDraftRevisionWriter draftRevisionWriter;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.rental.contract.implementation.ContractDocumentDecisionWriter documentDecisionWriter;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.rental.contract.implementation.ContractJobResultRecorder jobResultRecorder;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager tenantRegistrationManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        receipts.deleteAllInBatch();
        jdbc.update("delete from contract_ocr_attempts");
        documents.deleteAllInBatch();
        jobs.deleteAllInBatch();
        jdbc.update("""
                insert into contract_capacity_gate (capacity_gate_id, row_version, created_at, updated_at)
                values (1, 0, current_timestamp, current_timestamp)
                on conflict (capacity_gate_id) do nothing
                """);
    }

    @Test
    @DisplayName("제출된 검수 대기 문서는 전역 정원을 차지하고 다음 제출을 거절한다")
    void reviewPendingDocumentConsumesCapacity() {
        var waiting = document();
        waiting.awaitManualReview();
        documents.saveAndFlush(waiting);

        assertThat(documents.countCapacityConsumingDocuments()).isOne();
        assertThatThrownBy(() -> reserve(1))
                .isInstanceOf(ContractAdmissionExceededException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);
    }

    @Test
    @DisplayName("등록 또는 반려를 확정하면 제출 문서의 전역 정원이 해제된다")
    void decisionsReleaseCapacity() {
        var registered = document();
        registered.awaitManualReview();
        registered = documents.saveAndFlush(registered);
        registered.markRegistered(41L);
        documents.saveAndFlush(registered);
        assertThat(documents.countCapacityConsumingDocuments()).isZero();
        assertThatCode(() -> reserve(1)).doesNotThrowAnyException();

        var rejected = document();
        rejected.awaitManualReview();
        rejected = documents.saveAndFlush(rejected);
        assertThat(documents.countCapacityConsumingDocuments()).isOne();
        // 관리자 반려도 같은 DISCARDED 결정으로 끝난다. 반려 사유 기록은 landy-admin이 검증한다.
        rejected.markDiscarded();
        documents.saveAndFlush(rejected);
        assertThat(documents.countCapacityConsumingDocuments()).isZero();
        assertThatCode(() -> reserve(1)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("정원에 이미 포함된 실패 문서는 정원이 가득 차도 추가 예약 없이 재시도한다")
    void retryDoesNotReserveCapacityTwice() {
        UUID jobId = UUID.randomUUID();
        jobs.saveAndFlush(ContractJob.create(jobId, 7L, 11L, NOW.minusSeconds(60), NOW.plusSeconds(3600)));
        var failed = ContractDocumentStateFixture.failed(
                ContractDocument.create(UUID.randomUUID(), jobId, 7L, 11L, 0),
                UUID.randomUUID(),
                ContractFailureType.WORKER_TIMEOUT,
                true,
                NOW.minusSeconds(1));
        failed = documents.saveAndFlush(failed);
        assertThat(documents.countCapacityConsumingDocuments()).isOne();

        var result =
                retries.retry(7L, jobId.toString(), failed.getDocumentPublicId().toString(), "retry-key");

        assertThat(result.analysisStatus()).isEqualTo(ExternalContractAnalysisStatus.REVIEW_REQUIRED);
        assertThat(result.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.PENDING);
        assertThat(documents.countCapacityConsumingDocuments()).isOne();
        assertThat(receipts.count()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from contract_ocr_attempts", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("미제출 문서와 삭제된 검수 대기 문서는 정원에서 제외한다")
    void uploadingAndDeletedDocumentsDoNotConsumeCapacity() {
        documents.saveAndFlush(document());
        var deleted = document();
        deleted.awaitManualReview();
        deleted.markDeleted(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        documents.saveAndFlush(deleted);
        assertThat(documents.countCapacityConsumingDocuments()).isZero();
        assertThatCode(() -> reserve(1)).doesNotThrowAnyException();
    }

    private void reserve(int count) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(ignored -> admission.assertDocumentCapacity(count));
    }

    private ContractDocument document() {
        return ContractDocument.create(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L, 0);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = ContractDocument.class)
    @EnableJpaRepositories(basePackageClasses = ContractDocumentRepository.class)
    @Import({
        ContractAdmissionChecker.class,
        ContractDocumentService.class,
        com.landy.core.rental.contract.implementation.ContractDocumentReader.class,
        com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter.class,
        ContractWorkflowMapper.class,
        ContractRequestHasher.class,
        ContractIdempotencyExecutor.class,
        ContractIdempotencyReceiptStore.class,
        ContractJobReconciler.class
    })
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        ContractMetrics metrics(ContractStorageOutboxRepository storageOutbox, Clock clock) {
            return new ContractMetrics(new SimpleMeterRegistry(), storageOutbox, clock);
        }
    }
}
