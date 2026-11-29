package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;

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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.application.ContractOcrResultNotificationPort;
import com.landy.contractocr.application.dto.ContractOcrPrefixPurgeTask;
import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrTenantRegistrationReceipt;
import com.landy.contractocr.domain.event.ContractOcrResultReadyEvent;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.implementation.ContractOcrAdmissionChecker;
import com.landy.contractocr.implementation.ContractOcrAnalysisRetention;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrIdempotencyReceiptStore;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultNotifier;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrMetrics;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxRecorder;
import com.landy.contractocr.implementation.ContractOcrUserDataEraser;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRetentionRepository;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrTenantRegistrationReceiptRepository;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.global.config.JpaConfig;
import com.landy.core.rental.contract.application.ContractResultNotifications;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractTenantRegistrationReceipt;
import com.landy.core.rental.contract.domain.event.ContractResultReadyEvent;
import com.landy.core.rental.contract.implementation.ContractAdmissionChecker;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractIdempotencyReceiptStore;
import com.landy.core.rental.contract.implementation.ContractJobReconciler;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.implementation.ContractJobResultRecorder;
import com.landy.core.rental.contract.implementation.ContractMetrics;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxAppender;
import com.landy.core.rental.contract.implementation.ContractUserDataLifecycle;
import com.landy.core.rental.contract.infra.ContractAnalysisDataLifecycle;
import com.landy.core.rental.contract.infra.persistence.ContractAnalysisRetentionRepository;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.core.rental.contract.infra.persistence.ContractTenantRegistrationReceiptRepository;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;

/**
 * contract-ocr가 사용자 경로(core)와 같은 행을 바꾸는 계약서 업무(job 집계·결과 적재·멱등 영수증·등록 영수증·접수 한도·탈퇴 정리·
 * 분석 정리)가 같은 시작 데이터에서 같은 행을 남기고, 서로 쓴 행을 그대로 읽는지 실제 PostgreSQL 스키마에서 대조한다.
 *
 * <p>같은 시작 데이터로 한 번은 core가, 한 번은 contract-ocr가 같은 작업을 하게 한 뒤 관련 테이블을 PK를 뺀 전체 컬럼으로
 * 비교한다. 두 모듈의 Clock은 같은 서울 시간대 고정 시각이다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@RecordApplicationEvents
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrWorkflowCoreContractTest.InteropApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
class ContractOcrWorkflowCoreContractTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private static final LocalDateTime NOW_KST = LocalDateTime.ofInstant(NOW, SEOUL);
    private static final UUID JOB_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID FIRST = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SECOND = UUID.fromString("11111111-1111-1111-1111-111111111112");
    private static final UUID THIRD = UUID.fromString("11111111-1111-1111-1111-111111111113");
    private static final UUID OTHER_JOB_ID = UUID.fromString("22222222-2222-2222-2222-222222222229");
    private static final UUID OTHER_DOCUMENT = UUID.fromString("11111111-1111-1111-1111-111111111119");
    private static final Map<String, String> TABLES = new LinkedHashMap<>();

    static {
        TABLES.put("contract_uploads", "job_public_id");
        TABLES.put("contract_documents", "document_public_id");
        TABLES.put("contract_sources", "source_public_id");
        TABLES.put("contract_ocr_attempts", "attempt_public_id");
        TABLES.put("contract_stored_documents", "document_public_id");
        TABLES.put("contract_storage_outbox", "operation_key");
        TABLES.put("contract_ocr_action_outbox", "operation_key");
        TABLES.put("contract_ocr_outbox", "attempt_public_id");
        TABLES.put("contract_tenant_registration_receipts", "document_public_id");
        TABLES.put("contract_idempotency_receipts", "scope, user_id, idempotency_key_hash, created_at");
        TABLES.put("contract_ocr_analyses", "analysis_public_id");
        TABLES.put("contract_analysis_documents", "document_public_id");
    }

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractJobReconciler coreReconciler;

    @Autowired
    ContractOcrJobReconciler contractOcrReconciler;

    @Autowired
    ContractJobResultRecorder coreResultRecorder;

    @Autowired
    ContractOcrJobResultRecorder contractOcrResultRecorder;

    @Autowired
    ContractJobResultNotifier coreResultNotifier;

    @Autowired
    ContractOcrJobResultNotifier contractOcrResultNotifier;

    @Autowired
    ApplicationEvents applicationEvents;

    @Autowired
    ContractIdempotencyExecutor coreIdempotency;

    @Autowired
    ContractOcrIdempotencyExecutor contractOcrIdempotency;

    @Autowired
    ContractAdmissionChecker coreAdmission;

    @Autowired
    ContractOcrAdmissionChecker contractOcrAdmission;

    @Autowired
    ContractUserDataLifecycle coreContractLifecycle;

    @Autowired
    ContractAnalysisDataLifecycle coreAnalysisLifecycle;

    @Autowired
    ContractAnalysisRetentionRepository coreAnalysisRetention;

    @Autowired
    ContractOcrUserDataEraser contractOcrEraser;

    @Autowired
    ContractOcrAnalysisRetention contractOcrAnalysisRetention;

    @Autowired
    ContractTenantRegistrationReceiptRepository coreReceipts;

    @Autowired
    ContractOcrTenantRegistrationReceiptRepository contractOcrReceipts;

    @Autowired
    ContractDocumentRepository coreDocuments;

    @Autowired
    ContractOcrDocumentRepository contractOcrDocuments;

    @Autowired
    ContractOcrStorageOutboxAppender contractOcrStorageAppender;

    @Autowired
    ContractOcrStorageOutboxRecorder contractOcrStorageRecorder;

    @Autowired
    ContractStorageOutboxRepository coreStorageOutbox;

    @Autowired
    EntityManager entityManager;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ContractResultNotifications coreNotifications;

    @MockitoBean
    ContractOcrResultNotificationPort contractOcrNotifications;

    /** 사용자 탈퇴의 무료 횟수 정산은 landy-admin의 대조 테스트가 검증한다. 여기서는 문서·파일 정리 SQL만 대조한다. */
    @MockitoBean
    UsageAllowanceManager usageAllowanceManager;

    @BeforeEach
    void clean() {
        reset(coreNotifications, contractOcrNotifications);
        cleanTables();
    }

    @Test
    @DisplayName("job 집계 재계산은 어느 모듈이 해도 같은 상태·만료·결과 표시를 남긴다")
    void reconcileLeavesTheSameJob() {
        for (List<String> analysisStatuses : List.<List<String>>of(
                List.of("REVIEW_REQUIRED", "PROCESSING"),
                List.of("REVIEW_REQUIRED", "FINAL_FAILED"),
                List.of("RETRYABLE_FAILED"),
                List.of())) {
            for (String jobStatus : List.of("UPLOADING", "PROCESSING", "COMPLETED")) {
                Runnable fixture = () -> {
                    insertJob(JOB_ID, 7L, jobStatus, null, NOW_UTC.minusHours(1));
                    for (int index = 0; index < analysisStatuses.size(); index++) {
                        insertDocument(
                                index == 0 ? FIRST : SECOND,
                                JOB_ID,
                                7L,
                                index,
                                analysisStatuses.get(index),
                                "PENDING",
                                null);
                    }
                };
                Map<String, List<Map<String, Object>>> core = scenario(fixture, () -> coreReconciler.reconcile(JOB_ID));
                Map<String, List<Map<String, Object>>> contractOcr =
                        scenario(fixture, () -> contractOcrReconciler.reconcile(JOB_ID));

                assertThat(contractOcr).as("%s/%s", jobStatus, analysisStatuses).isEqualTo(core);
            }
        }
        Map<String, List<Map<String, Object>>> missing =
                scenario(() -> {}, () -> contractOcrReconciler.reconcile(JOB_ID));
        assertThat(missing.get("contract_uploads")).isEmpty();
    }

    @Test
    @DisplayName("결과 적재는 어느 모듈이 해도 같은 조건에서 같은 집계를 넘기고 같은 결과 표시를 남긴다")
    void recordIfSettledEnqueuesTheSameResult() {
        record Case(String jobStatus, LocalDateTime notifiedAt, List<String> decisions) {}
        for (Case settled : List.of(
                new Case("COMPLETED", null, List.of("REGISTERED")),
                new Case("COMPLETED", null, List.of("REGISTERED", "DISCARDED")),
                new Case("COMPLETED", null, List.of("REGISTERED", "REGISTERED")),
                new Case("COMPLETED", null, List.of("DISCARDED")),
                new Case("COMPLETED", null, List.of("REGISTERED", "PENDING")),
                new Case("COMPLETED", null, List.of()),
                new Case("PROCESSING", null, List.of("REGISTERED")),
                new Case("COMPLETED", NOW_UTC.minusHours(1), List.of("REGISTERED")))) {
            Runnable fixture = () -> {
                insertJob(JOB_ID, 7L, settled.jobStatus(), settled.notifiedAt(), NOW_UTC.minusHours(1));
                for (int index = 0; index < settled.decisions().size(); index++) {
                    String decision = settled.decisions().get(index);
                    insertDocument(
                            index == 0 ? FIRST : SECOND,
                            JOB_ID,
                            7L,
                            index,
                            "REGISTERED".equals(decision) || "PENDING".equals(decision)
                                    ? "REVIEW_REQUIRED"
                                    : "FINAL_FAILED",
                            decision,
                            "REGISTERED".equals(decision) ? 41L + index : null);
                }
            };
            List<Object> coreCall = new ArrayList<>();
            List<Object> contractOcrCall = new ArrayList<>();
            Map<String, List<Map<String, Object>>> core = scenario(fixture, () -> {
                reset(coreNotifications);
                Object result = coreResultRecorder.recordIfSettled(JOB_ID);
                coreCall.add(
                        result == null
                                ? null
                                : List.of(
                                        ((com.landy.core.rental.contract.application.dto.ContractJobResult) result)
                                                .registeredCount(),
                                        ((com.landy.core.rental.contract.application.dto.ContractJobResult) result)
                                                .failedCount()));
                org.mockito.Mockito.mockingDetails(coreNotifications)
                        .getInvocations()
                        .forEach(invocation -> coreCall.add(Arrays.asList(invocation.getArguments())));
            });
            Map<String, List<Map<String, Object>>> contractOcr = scenario(fixture, () -> {
                reset(contractOcrNotifications);
                var result = contractOcrResultRecorder.recordIfSettled(JOB_ID);
                contractOcrCall.add(result == null ? null : List.of(result.registeredCount(), result.failedCount()));
                org.mockito.Mockito.mockingDetails(contractOcrNotifications)
                        .getInvocations()
                        .forEach(invocation -> contractOcrCall.add(Arrays.asList(invocation.getArguments())));
            });

            assertThat(contractOcr).as(settled.toString()).isEqualTo(core);
            assertThat(contractOcrCall).as(settled.toString()).isEqualTo(coreCall);
        }
    }

    @Test
    @DisplayName("결과 적재 port 호출은 사용자 경로와 같은 인자(소유자·job·등록·실패·단일 임차인·단일 문서)다")
    void recordIfSettledPassesTheSameArguments() {
        insertJob(JOB_ID, 7L, "COMPLETED", null, NOW_UTC.minusHours(1));
        insertDocument(FIRST, JOB_ID, 7L, 0, "REVIEW_REQUIRED", "REGISTERED", 41L);

        contractOcrResultRecorder.recordIfSettled(JOB_ID);

        verify(contractOcrNotifications).enqueue(7L, JOB_ID.toString(), 1, 0, 41L, FIRST.toString());
        verify(contractOcrNotifications, never()).dispatchReady(anyInt());
        assertThat(jdbc.queryForObject(
                        "select result_notified_at from contract_uploads where job_public_id = ?",
                        LocalDateTime.class,
                        JOB_ID))
                .isEqualTo(NOW_UTC);
    }

    @Test
    @DisplayName("관리자가 조용히 반려한 문서는 두 결과 경로 모두 같은 집계·식별자·완료 표시를 남긴다")
    void resultReadersRespectSilentRejectionsWrittenByAdmin() {
        record Case(List<String> decisions, int registered, int failed, UUID documentId, boolean settled) {}
        for (Case result : List.of(
                new Case(List.of("SILENT"), 0, 0, null, true),
                new Case(List.of("SILENT", "SILENT"), 0, 0, null, true),
                new Case(List.of("SILENT", "REGISTERED"), 1, 0, SECOND, true),
                new Case(List.of("SILENT", "DISCARDED"), 0, 1, SECOND, true),
                new Case(List.of("SILENT", "REGISTERED", "DISCARDED"), 1, 1, null, true),
                new Case(List.of("SILENT", "PENDING"), 0, 0, null, false))) {
            Runnable fixture = () -> seedSilentResults(result.decisions());
            List<List<Object>> coreCalls = new ArrayList<>();
            List<List<Object>> contractOcrCalls = new ArrayList<>();
            Map<String, List<Map<String, Object>>> core = scenario(fixture, () -> {
                reset(coreNotifications);
                applicationEvents.clear();
                var recorded = coreResultRecorder.recordIfSettled(JOB_ID);
                assertThat(coreResultRecorder.recordIfSettled(JOB_ID)).isNull();
                coreCalls.addAll(notificationArguments(coreNotifications));
                assertThat(recorded == null).isEqualTo(!result.settled() || result.registered() + result.failed() == 0);
                assertThat(applicationEvents.stream(ContractResultReadyEvent.class)
                                .count())
                        .isEqualTo(coreCalls.size());
            });
            Map<String, List<Map<String, Object>>> contractOcr = scenario(fixture, () -> {
                reset(contractOcrNotifications);
                applicationEvents.clear();
                var recorded = contractOcrResultRecorder.recordIfSettled(JOB_ID);
                assertThat(contractOcrResultRecorder.recordIfSettled(JOB_ID)).isNull();
                contractOcrCalls.addAll(notificationArguments(contractOcrNotifications));
                assertThat(recorded == null).isEqualTo(!result.settled() || result.registered() + result.failed() == 0);
                assertThat(applicationEvents.stream(ContractOcrResultReadyEvent.class)
                                .count())
                        .isEqualTo(contractOcrCalls.size());
            });

            assertThat(contractOcr).as(result.toString()).isEqualTo(core);
            assertThat(contractOcrCalls).as(result.toString()).isEqualTo(coreCalls);
            assertThat(resultMarked(JOB_ID)).isEqualTo(result.settled());
            if (result.settled() && result.registered() + result.failed() > 0) {
                assertThat(coreCalls)
                        .containsExactly(Arrays.asList(
                                7L,
                                JOB_ID.toString(),
                                result.registered(),
                                result.failed(),
                                result.registered() == 1 ? 42L : null,
                                result.documentId() == null
                                        ? null
                                        : result.documentId().toString()));
            } else {
                verifyNoInteractions(coreNotifications, contractOcrNotifications);
            }
        }
    }

    @Test
    @DisplayName("core가 관리자 반려 문서의 다른 상태를 갱신해도 조용한 종결 정책은 유지된다")
    void coreUpdatesPreserveTheAdminNotificationPolicy() {
        seedSilentResults(List.of("SILENT"));

        transaction.executeWithoutResult(ignored -> {
            ContractDocument document =
                    coreDocuments.findByDocumentPublicIdForUpdate(FIRST).orElseThrow();
            assertThat(document.isResultNotificationSuppressed()).isTrue();
            document.markStoredActive();
            coreDocuments.flush();
        });

        assertThat(jdbc.queryForObject(
                        "select result_notification_suppressed from contract_documents where document_public_id = ?",
                        Boolean.class,
                        FIRST))
                .isTrue();
        assertThat(coreResultRecorder.recordIfSettled(JOB_ID)).isNull();
        assertThat(resultMarked(JOB_ID)).isTrue();
        verifyNoInteractions(coreNotifications, contractOcrNotifications);
    }

    @Test
    @DisplayName("어느 회수가 실행돼도 조용한 업로드를 완료 표시하고 일반 결과만 한 번 적재한다")
    void recoveryMarksSilentResultsWithoutEnqueuingThem() {
        Runnable fixture = () -> {
            seedSilentResults(List.of("SILENT", "SILENT"));
            insertJob(OTHER_JOB_ID, 8L, "COMPLETED", null, NOW_UTC.minusHours(1));
            insertDocument(OTHER_DOCUMENT, OTHER_JOB_ID, 8L, 0, "FINAL_FAILED", "DISCARDED", null);
        };
        Map<String, List<Map<String, Object>>> core = scenario(fixture, () -> {
            reset(coreNotifications);
            applicationEvents.clear();
            assertThat(coreResultNotifier.reconcileUnnotified(10)).isOne();
            assertThat(coreResultNotifier.reconcileUnnotified(10)).isZero();
            verify(coreNotifications).enqueueResult(8L, OTHER_JOB_ID.toString(), 0, 1, null, OTHER_DOCUMENT.toString());
            verifyNoMoreInteractions(coreNotifications);
            assertThat(applicationEvents.stream(ContractResultReadyEvent.class).count())
                    .isOne();
        });
        Map<String, List<Map<String, Object>>> contractOcr = scenario(fixture, () -> {
            reset(contractOcrNotifications);
            applicationEvents.clear();
            assertThat(contractOcrResultNotifier.reconcileUnnotified(10)).isOne();
            assertThat(contractOcrResultNotifier.reconcileUnnotified(10)).isZero();
            verify(contractOcrNotifications)
                    .enqueue(8L, OTHER_JOB_ID.toString(), 0, 1, null, OTHER_DOCUMENT.toString());
            verifyNoMoreInteractions(contractOcrNotifications);
            assertThat(applicationEvents.stream(ContractOcrResultReadyEvent.class)
                            .count())
                    .isOne();
        });

        assertThat(contractOcr).isEqualTo(core);
        assertThat(resultMarked(JOB_ID)).isTrue();
        assertThat(resultMarked(OTHER_JOB_ID)).isTrue();
    }

    @Test
    @DisplayName("업로드가 다시 열려 결과 표시를 초기화해도 이전 조용한 반려는 다음 결과에서 제외된다")
    void reopeningAJobKeepsSilentDocumentsOutOfTheNextResult() {
        for (boolean useCoreReader : List.of(true, false)) {
            clean();
            seedSilentResults(List.of("SILENT"));
            assertThat(coreResultRecorder.recordIfSettled(JOB_ID)).isNull();
            assertThat(resultMarked(JOB_ID)).isTrue();

            insertDocument(SECOND, JOB_ID, 7L, 1, "UPLOADING", "PENDING", null);
            coreReconciler.reconcile(JOB_ID);
            assertThat(resultMarked(JOB_ID)).isFalse();
            transaction.executeWithoutResult(ignored -> {
                ContractDocument document =
                        coreDocuments.findByDocumentPublicIdForUpdate(SECOND).orElseThrow();
                document.awaitManualReview();
                document.markRegistered(42L);
                coreDocuments.flush();
            });
            coreReconciler.reconcile(JOB_ID);

            if (useCoreReader) {
                coreResultRecorder.recordIfSettled(JOB_ID);
                verify(coreNotifications).enqueueResult(7L, JOB_ID.toString(), 1, 0, 42L, SECOND.toString());
                verifyNoMoreInteractions(coreNotifications);
            } else {
                contractOcrResultRecorder.recordIfSettled(JOB_ID);
                verify(contractOcrNotifications).enqueue(7L, JOB_ID.toString(), 1, 0, 42L, SECOND.toString());
                verifyNoMoreInteractions(contractOcrNotifications);
            }
            assertThat(resultMarked(JOB_ID)).isTrue();
            assertThat(coreDocuments
                            .findByDocumentPublicIdAndDeletedAtIsNull(FIRST)
                            .orElseThrow()
                            .isResultNotificationSuppressed())
                    .isTrue();
        }
    }

    /** 관리자 엔티티로 최초 반려를 실제 저장한 뒤 사용자/관리자 결과 reader가 같은 행을 다시 읽도록 한다. */
    private void seedSilentResults(List<String> decisions) {
        insertJob(JOB_ID, 7L, "COMPLETED", null, NOW_UTC.minusHours(1));
        List<UUID> documentIds = List.of(FIRST, SECOND, THIRD);
        for (int index = 0; index < decisions.size(); index++) {
            String decision = decisions.get(index);
            UUID documentId = documentIds.get(index);
            insertDocument(
                    documentId,
                    JOB_ID,
                    7L,
                    index,
                    "DISCARDED".equals(decision) ? "FINAL_FAILED" : "REVIEW_REQUIRED",
                    "SILENT".equals(decision) ? "PENDING" : decision,
                    "REGISTERED".equals(decision) ? 41L + index : null);
            if ("SILENT".equals(decision)) {
                transaction.executeWithoutResult(ignored -> {
                    ContractOcrDocument document = contractOcrDocuments
                            .findByDocumentPublicIdForUpdate(documentId)
                            .orElseThrow();
                    document.rejectManually("DUPLICATE", false);
                    contractOcrDocuments.flush();
                });
                assertThat(coreDocuments
                                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                                .orElseThrow()
                                .isResultNotificationSuppressed())
                        .isTrue();
            }
        }
    }

    private boolean resultMarked(UUID jobId) {
        return jdbc.queryForObject(
                "select result_notified_at is not null from contract_uploads where job_public_id = ?",
                Boolean.class,
                jobId);
    }

    private static List<List<Object>> notificationArguments(Object notifications) {
        return org.mockito.Mockito.mockingDetails(notifications).getInvocations().stream()
                .map(invocation -> Arrays.asList(invocation.getArguments()))
                .toList();
    }

    @Test
    @DisplayName("멱등 영수증은 어느 모듈이 선점해도 같은 행이고 다른 모듈이 같은 키를 재생·충돌로 판정한다")
    void idempotencyReceiptsAreSharedBothWays() {
        String payloadHash = "a".repeat(64);
        String otherPayloadHash = "b".repeat(64);
        Map<String, List<Map<String, Object>>> core = scenario(
                () -> {},
                () -> assertThat(coreIdempotency.execute(
                                "DOCUMENT_RETRY",
                                7L,
                                "admin-retry-x",
                                payloadHash,
                                FIRST,
                                () -> "action",
                                id -> "replay:" + id))
                        .isEqualTo("action"));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                () -> {},
                () -> assertThat(contractOcrIdempotency.execute(
                                "DOCUMENT_RETRY",
                                7L,
                                "admin-retry-x",
                                payloadHash,
                                FIRST,
                                () -> "action",
                                id -> "replay:" + id))
                        .isEqualTo("action"));
        assertThat(contractOcr).isEqualTo(core);

        // contract-ocr가 남긴 영수증을 사용자 경로가 재생·충돌로 판정한다.
        assertThat(coreIdempotency.execute(
                        "DOCUMENT_RETRY",
                        7L,
                        "admin-retry-x",
                        payloadHash,
                        FIRST,
                        () -> "action",
                        id -> "replay:" + id))
                .isEqualTo("replay:" + FIRST);
        assertThatThrownBy(() -> coreIdempotency.execute(
                        "DOCUMENT_RETRY", 7L, "admin-retry-x", otherPayloadHash, FIRST, () -> "action", id -> "x"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT));

        // 사용자 경로가 남긴 영수증을 contract-ocr가 재생·충돌로 판정한다.
        cleanTables();
        coreIdempotency.execute("DOCUMENT_RETRY", 7L, "user-key", payloadHash, SECOND, () -> "action", id -> "x");
        assertThat(contractOcrIdempotency.execute(
                        "DOCUMENT_RETRY", 7L, "user-key", payloadHash, SECOND, () -> "action", id -> "replay:" + id))
                .isEqualTo("replay:" + SECOND);
        assertThatThrownBy(() -> contractOcrIdempotency.execute(
                        "DOCUMENT_RETRY", 7L, "user-key", otherPayloadHash, SECOND, () -> "action", id -> "x"))
                .isInstanceOfSatisfying(
                        ContractOcrException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT));
    }

    @Test
    @DisplayName("만료 영수증 정리는 어느 모듈이 해도 scope와 무관하게 같은 행을 같은 시각으로 삭제 표시한다")
    void expiredReceiptsAreDeletedTheSameWay() {
        Runnable fixture = () -> {
            insertReceipt("DOCUMENT_RETRY", 7L, "k1", NOW_UTC.minusSeconds(1));
            insertReceipt("JOB_CREATE", 8L, "k2", NOW_UTC.minusHours(30));
            insertReceipt("DOCUMENT_RETRY", 9L, "k3", NOW_UTC.plusSeconds(1));
        };
        Map<String, List<Map<String, Object>>> core = scenario(
                fixture, () -> assertThat(coreIdempotency.deleteExpired(100)).isEqualTo(2));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                fixture,
                () -> assertThat(contractOcrIdempotency.deleteExpired(100)).isEqualTo(2));

        assertThat(contractOcr).isEqualTo(core);
    }

    @Test
    @DisplayName("등록 영수증은 어느 모듈이 저장해도 같은 행이고 사용자 경로가 contract-ocr의 영수증을 재생한다")
    void tenantRegistrationReceiptsAreShared() {
        Map<String, List<Map<String, Object>>> core = scenario(
                () -> {},
                () -> transaction.executeWithoutResult(
                        status -> coreReceipts.save(ContractTenantRegistrationReceipt.builder()
                                .documentPublicId(FIRST)
                                .userId(7L)
                                .idempotencyKeyHash("k".repeat(64))
                                .payloadHash("p".repeat(64))
                                .tenantId(41L)
                                .build())));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                () -> {},
                () -> transaction.executeWithoutResult(status -> contractOcrReceipts.save(
                        ContractOcrTenantRegistrationReceipt.create(FIRST, 7L, "k".repeat(64), "p".repeat(64), 41L))));

        assertThat(contractOcr).isEqualTo(core);
        ContractTenantRegistrationReceipt read = coreReceipts
                .findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, FIRST)
                .orElseThrow();
        assertThat(read.replay("k".repeat(64), "p".repeat(64))).isEqualTo(41L);
    }

    @Test
    @DisplayName("전역 검수 한도는 두 모듈이 같은 행을 같은 기준으로 세고 같은 오류 코드로 거절한다")
    void admissionCountsTheSameDocuments() {
        insertJob(JOB_ID, 7L, "PROCESSING", null, NOW_UTC.minusHours(1));
        for (int index = 0; index < 100; index++) {
            insertDocument(UUID.randomUUID(), JOB_ID, 7L, index, "REVIEW_REQUIRED", "PENDING", null);
        }
        insertDocument(UUID.randomUUID(), JOB_ID, 7L, 100, "UPLOADING", "PENDING", null);
        insertDocument(UUID.randomUUID(), JOB_ID, 7L, 101, "FINAL_FAILED", "DISCARDED", null);

        transaction.executeWithoutResult(status -> coreAdmission.assertDocumentCapacity(0));
        transaction.executeWithoutResult(status -> contractOcrAdmission.assertDocumentCapacity(0));

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> coreAdmission.assertDocumentCapacity(1)))
                .isInstanceOfSatisfying(
                        ContractAdmissionExceededException.class,
                        exception -> assertThat(exception.getErrorCode().name())
                                .isEqualTo("CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED"));
        assertThatThrownBy(() ->
                        transaction.executeWithoutResult(status -> contractOcrAdmission.assertDocumentCapacity(1)))
                .isInstanceOfSatisfying(ContractOcrRetryableException.class, exception -> {
                    assertThat(exception.getErrorCode().name())
                            .isEqualTo("CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED");
                    assertThat(exception.getRetryAfter()).isEqualTo(java.time.Duration.ofSeconds(30));
                });
    }

    @Test
    @DisplayName("관리자 탈퇴의 계약서 정리는 사용자 탈퇴의 계약서·분석 정리와 같은 행을 같은 값으로 바꾸고 다른 회원 행은 그대로 둔다")
    void accountDeletionErasesTheSameRows() {
        Map<String, List<Map<String, Object>>> core = scenario(
                this::accountFixture,
                () -> transaction.executeWithoutResult(status -> {
                    coreContractLifecycle.deleteForUser(7L);
                    coreAnalysisLifecycle.deleteForUser(7L);
                }));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                this::accountFixture,
                () -> transaction.executeWithoutResult(status -> {
                    contractOcrEraser.eraseDocuments(7L);
                    contractOcrEraser.eraseAnalyses(7L);
                }));

        assertThat(contractOcr).isEqualTo(core);
        assertThat(contractOcr.get("contract_storage_outbox"))
                .filteredOn(row -> "PURGE_PREFIX".equals(row.get("operation_type")))
                .extracting(row -> row.get("operation_key"))
                .containsExactlyInAnyOrder("PURGE:" + FIRST, "PURGE:" + SECOND);
        assertThat(contractOcr.get("contract_documents"))
                .filteredOn(row -> OTHER_DOCUMENT.equals(row.get("document_public_id")))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("deleted_at", null));
    }

    @Test
    @DisplayName("문서 반려·삭제의 분석 정리는 사용자 경로와 같은 행을 같은 값으로 바꾼다")
    void documentAnalysisErasureMatchesCore() {
        Map<String, List<Map<String, Object>>> core = scenario(
                this::accountFixture,
                () -> transaction.executeWithoutResult(
                        status -> coreAnalysisRetention.eraseForDocument(FIRST, NOW_KST)));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                this::accountFixture,
                () -> transaction.executeWithoutResult(status -> contractOcrAnalysisRetention.eraseForDocument(FIRST)));

        assertThat(contractOcr).isEqualTo(core);
    }

    @Test
    @DisplayName("업무 문서가 없는 분석도 두 모듈이 같은 개인정보를 지우고 문서별 표식을 보존한다")
    void orphanDocumentAnalysisErasureMatchesCore() {
        Runnable fixture = () -> {
            accountFixture();
            jdbc.update("delete from contract_documents where document_public_id = ?", FIRST);
        };
        Map<String, List<Map<String, Object>>> core = scenario(
                fixture,
                () -> transaction.executeWithoutResult(
                        status -> coreAnalysisRetention.eraseForDocument(FIRST, NOW_KST)));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                fixture,
                () -> transaction.executeWithoutResult(status -> contractOcrAnalysisRetention.eraseForDocument(FIRST)));

        assertThat(contractOcr).isEqualTo(core);
        assertThat(contractOcr.get("contract_ocr_analyses"))
                .filteredOn(row -> FIRST.equals(row.get("document_public_id")))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("source_payload_json", "{}")
                        .containsEntry("result_json", null));
        assertThat(contractOcr.get("contract_analysis_documents"))
                .filteredOn(row -> FIRST.equals(row.get("document_public_id")))
                .hasSize(1);
    }

    @Test
    @DisplayName("두 모듈의 문서 엔티티는 같은 row_version을 공유해 오래된 상태의 덮어쓰기를 서로 막는다")
    void documentVersionIsSharedBothWays() {
        insertJob(JOB_ID, 7L, "PROCESSING", null, NOW_UTC.minusHours(1));
        insertDocument(FIRST, JOB_ID, 7L, 0, "REVIEW_REQUIRED", "PENDING", null);
        ContractDocument staleCore = transaction.execute(status ->
                coreDocuments.findByDocumentPublicIdAndDeletedAtIsNull(FIRST).orElseThrow());

        transaction.executeWithoutResult(status -> contractOcrDocuments
                .findByDocumentPublicIdForUpdate(FIRST)
                .orElseThrow()
                .markStoredActive());

        staleCore.markDiscarded();
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> coreDocuments.save(staleCore)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        ContractOcrDocument staleContractOcr = transaction.execute(status -> contractOcrDocuments
                .findByDocumentPublicIdAndDeletedAtIsNull(FIRST)
                .orElseThrow());
        transaction.executeWithoutResult(status -> coreDocuments
                .findByDocumentPublicIdForUpdate(FIRST)
                .orElseThrow()
                .clearStoredDocument());
        staleContractOcr.markDiscarded();
        // 공유 EntityManager의 merge는 Repository 예외 변환을 거치지 않으므로 JPA 낙관적 잠금 예외로도 올 수 있다.
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> entityManager.merge(staleContractOcr)))
                .isInstanceOfAny(ObjectOptimisticLockingFailureException.class, OptimisticLockException.class);
        assertThat(jdbc.queryForMap(
                        "select decision_status, stored_document_status, row_version from contract_documents"
                                + " where document_public_id = ?",
                        FIRST))
                .containsEntry("decision_status", "PENDING")
                .containsEntry("stored_document_status", null)
                .containsEntry("row_version", 2L);
    }

    // 탈퇴 대상(7)의 두 문서와 다른 회원(8)의 문서. 보관 행·두 파티션의 보존 작업·후속 작업·영수증·분석이 모두 있다.
    private void accountFixture() {
        insertJob(JOB_ID, 7L, "COMPLETED", null, NOW_UTC.minusHours(1));
        insertDocument(FIRST, JOB_ID, 7L, 0, "REVIEW_REQUIRED", "PENDING", null);
        insertDocument(SECOND, JOB_ID, 7L, 1, "FINAL_FAILED", "DISCARDED", null);
        insertJob(OTHER_JOB_ID, 8L, "COMPLETED", null, NOW_UTC.minusHours(1));
        insertDocument(OTHER_DOCUMENT, OTHER_JOB_ID, 8L, 0, "REVIEW_REQUIRED", "PENDING", null);
        for (UUID documentId : List.of(FIRST, SECOND, OTHER_DOCUMENT)) {
            long userId = documentId.equals(OTHER_DOCUMENT) ? 8L : 7L;
            UUID jobId = documentId.equals(OTHER_DOCUMENT) ? OTHER_JOB_ID : JOB_ID;
            insertSource(documentId, jobId, userId);
            insertAttempt(documentId, jobId, userId);
            insertAnalysis(documentId, userId);
            insertActionOutbox(documentId, jobId);
            insertLegacyOutbox(documentId, jobId);
            insertStorageOutbox("PROMOTE:DRAFT:" + documentId + ":1:c2hh", documentId, null);
            insertStorageOutbox("PROMOTE:" + documentId, documentId, documentId);
            insertTenantReceipt(documentId, userId);
            insertReceipt("DOCUMENT_RETRY", userId, "key-" + documentId, NOW_UTC.plusHours(1));
        }
        // 보관 행은 첫 문서와 다른 회원 문서에만 있다. 둘째 문서는 workflow 경로로 삭제 대상이 된다.
        insertStored(FIRST, JOB_ID, 7L, "ACTIVE");
        insertStored(OTHER_DOCUMENT, OTHER_JOB_ID, 8L, "ACTIVE");
    }

    /** 표를 비우고 시작 데이터를 만든 뒤 작업을 실행하고, PK를 뺀 계약서 테이블 전체 행을 돌려준다. */
    private Map<String, List<Map<String, Object>>> scenario(Runnable fixture, Runnable action) {
        cleanTables();
        fixture.run();
        action.run();
        Map<String, List<Map<String, Object>>> snapshot = new LinkedHashMap<>();
        TABLES.forEach((table, orderBy) -> snapshot.put(table, ContractOcrTableSnapshots.rows(jdbc, table, orderBy)));
        return snapshot;
    }

    @Test
    @DisplayName("contract-ocr가 적재·처리한 파일 작업은 사용자 경로 적체 gauge의 다음 관측에 바로 반영된다")
    void coreStorageGaugeReflectsRowsHandledByContractOcr() {
        MeterRegistry registry = new SimpleMeterRegistry();
        new ContractMetrics(registry, coreStorageOutbox, Clock.fixed(NOW, SEOUL));
        String prefix = "temporary/users/7/jobs/" + JOB_ID + "/documents/" + FIRST + "/";
        assertThat(registry.get("contract.ocr.storage.outbox.backlog").gauge().value())
                .isZero();

        // 관리자 대행 탈퇴·반려가 쓰는 contract-ocr 적재 경로다. 사용자 경로 회수는 실행하지 않는다.
        transaction.executeWithoutResult(ignored -> contractOcrStorageAppender.enqueuePurge(FIRST, prefix));
        jdbc.update(
                "update contract_storage_outbox set created_at = ? where operation_key = ?",
                NOW_KST.minusSeconds(90),
                "PURGE:" + FIRST);
        assertThat(registry.get("contract.ocr.storage.outbox.backlog").gauge().value())
                .isEqualTo(1.0);
        assertThat(registry.get("contract.ocr.storage.outbox.oldest.age.seconds")
                        .gauge()
                        .value())
                .isEqualTo(90.0);

        // contract-ocr 회수가 같은 작업을 선점·완료한다.
        List<ContractOcrStorageMessage> claimed = contractOcrStorageRecorder.claim(10);
        assertThat(claimed)
                .singleElement()
                .satisfies(message -> contractOcrStorageRecorder.completePurge(
                        message.id(), new ContractOcrPrefixPurgeTask(FIRST, prefix)));
        assertThat(registry.get("contract.ocr.storage.outbox.backlog").gauge().value())
                .isZero();
        assertThat(registry.get("contract.ocr.storage.outbox.oldest.age.seconds")
                        .gauge()
                        .value())
                .isZero();
    }

    private void cleanTables() {
        TABLES.keySet().forEach(table -> jdbc.update("delete from " + table));
    }

    private void insertJob(
            UUID jobId, Long userId, String status, LocalDateTime notifiedAt, LocalDateTime completedAt) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update(
                """
                insert into contract_uploads
                    (job_public_id, user_id, property_id, status, expires_at, committed_at, completed_at,
                     result_notified_at, row_version, created_at, updated_at)
                values (?, ?, 11, ?, ?, null, ?, ?, 0, ?, ?)
                """,
                jobId,
                userId,
                status,
                NOW_UTC.plusDays(1),
                "COMPLETED".equals(status) ? completedAt : null,
                notifiedAt,
                created,
                created);
    }

    private void insertDocument(
            UUID documentId, UUID jobId, Long userId, int index, String analysis, String decision, Long tenantId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, tenant_id, draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, ?, 11, ?, ?, ?, ?, 0, 0, 0, ?, ?)
                """, documentId, jobId, userId, index, analysis, decision, tenantId, created, created);
    }

    private void insertSource(UUID documentId, UUID jobId, Long userId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update(
                """
                insert into contract_sources
                    (source_public_id, document_public_id, job_public_id, user_id, source_index, status, object_key,
                     object_version_id, checksum_sha256, content_type, content_length, created_at, updated_at)
                values (?, ?, ?, ?, 0, 'COMMITTED', 'key', 'v1', 'c2hh', 'image/jpeg', 10, ?, ?)
                """,
                UUID.nameUUIDFromBytes(("source-" + documentId).getBytes()),
                documentId,
                jobId,
                userId,
                created,
                created);
    }

    private void insertAttempt(UUID documentId, UUID jobId, Long userId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_ocr_attempts
                    (attempt_public_id, document_public_id, job_public_id, user_id, stage, status, deadline_at,
                     retry_count, created_at, updated_at)
                values (?, ?, ?, ?, 'ANALYSIS', 'PROCESSING', ?, 0, ?, ?)
                """, documentId, documentId, jobId, userId, NOW_UTC.plusMinutes(5), created, created);
    }

    private void insertAnalysis(UUID documentId, Long userId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update(
                """
                insert into contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at,
                     deadline_at, source_payload_json, result_json, created_at, updated_at)
                values (?, ?, ?, 1, 'SUCCEEDED', ?, ?, '{"sources":[]}', '{"values":{}}', ?, ?)
                """,
                UUID.nameUUIDFromBytes(("analysis-" + documentId).getBytes()),
                documentId,
                userId,
                java.sql.Timestamp.from(NOW.minusSeconds(3600)),
                java.sql.Timestamp.from(NOW.minusSeconds(3300)),
                created,
                created);
    }

    private void insertActionOutbox(UUID documentId, UUID jobId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_ocr_action_outbox
                    (operation_key, operation_type, status, job_public_id, document_public_id, attempt_public_id,
                     payload_json, available_at, attempts, created_at, updated_at)
                values (?, 'AUTO_REGISTER', 'PENDING', ?, ?, ?, '{}', ?, 0, ?, ?)
                """, "AUTO_REGISTER:" + documentId, jobId, documentId, documentId, NOW_UTC, created, created);
    }

    private void insertLegacyOutbox(UUID documentId, UUID jobId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_ocr_outbox
                    (event_type, status, job_public_id, document_public_id, attempt_public_id, payload_json,
                     available_at, attempts, created_at, updated_at)
                values ('ANALYZE_CONTRACT', 'PENDING', ?, ?, ?, '{}', ?, 0, ?, ?)
                """, jobId, documentId, documentId, NOW_UTC, created, created);
    }

    private void insertStorageOutbox(String key, UUID documentId, UUID attemptId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, document_public_id, attempt_public_id, payload_json,
                     available_at, attempts, created_at, updated_at)
                values (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, ?, '{}', ?, 0, ?, ?)
                """, key, documentId, attemptId, NOW_UTC, created, created);
    }

    private void insertTenantReceipt(UUID documentId, Long userId) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_tenant_registration_receipts
                    (document_public_id, user_id, idempotency_key_hash, payload_hash, tenant_id, created_at, updated_at)
                values (?, ?, 'k', 'p', 41, ?, ?)
                """, documentId, userId, created, created);
    }

    private void insertReceipt(String scope, Long userId, String keyHash, LocalDateTime expiresAt) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update("""
                insert into contract_idempotency_receipts
                    (scope, user_id, resource_public_id, idempotency_key_hash, payload_hash,
                     response_resource_public_id, expires_at, created_at, updated_at)
                values (?, ?, ?, ?, 'p', ?, ?, ?, ?)
                """, scope, userId, FIRST, keyHash, FIRST, expiresAt, created, created);
    }

    private void insertStored(UUID documentId, UUID jobId, Long userId, String status) {
        LocalDateTime created = NOW_KST.minusHours(2);
        jdbc.update(
                """
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_revision, warning_count,
                     created_at, updated_at)
                values (?, ?, 11, ?, ?, 0, 0, ?, ?)
                """,
                documentId,
                userId,
                "temporary/users/" + userId + "/jobs/" + jobId + "/documents/" + documentId + "/",
                status,
                created,
                created);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = {ContractOcrDocument.class, ContractDocument.class})
    @EnableJpaRepositories(basePackageClasses = {ContractOcrDocumentRepository.class, ContractDocumentRepository.class})
    @Import({
        JpaConfig.class,
        ContractJobReconciler.class,
        ContractJobResultRecorder.class,
        ContractJobResultNotifier.class,
        ContractRequestHasher.class,
        ContractIdempotencyReceiptStore.class,
        ContractIdempotencyExecutor.class,
        ContractMetrics.class,
        ContractAdmissionChecker.class,
        ContractStorageOutboxAppender.class,
        ContractDocumentKeyFactory.class,
        ContractUserDataLifecycle.class,
        ContractAnalysisRetentionRepository.class,
        ContractAnalysisDataLifecycle.class,
        ContractOcrJobReconciler.class,
        ContractOcrJobResultRecorder.class,
        ContractOcrJobResultNotifier.class,
        ContractOcrRequestHasher.class,
        ContractOcrIdempotencyReceiptStore.class,
        ContractOcrIdempotencyExecutor.class,
        ContractOcrMetrics.class,
        ContractOcrAdmissionChecker.class,
        ContractOcrStorageOutboxAppender.class,
        ContractOcrStorageOutboxRecorder.class,
        ContractOcrKeyFactory.class,
        ContractOcrUserDataEraser.class,
        ContractOcrAnalysisRetentionRepository.class,
        ContractOcrAnalysisRetention.class
    })
    static class InteropApplication {

        /** 사용자 경로가 타입으로 주입받는 Clock이다. 감사 시각(KST)과 업무 시각(UTC)이 갈라지도록 서울 시간대로 둔다. */
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, SEOUL);
        }

        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        Clock contractOcrClock() {
            return Clock.fixed(NOW, SEOUL);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }
}
