package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.application.MaintenanceRequestService;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestReader;
import com.landy.core.maintenance.infra.persistence.MaintenanceQuoteRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCloseReason;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

/**
 * 회신 정정과 변경 전후 이력이 실제 PostgreSQL에서 한 트랜잭션으로 저장되고, 사용자 경로의 공개 조회가 정정 값을 바로 읽는지
 * 검증한다. 사용자 경로가 만든 행과 마감을 기준으로 관리자 정정의 저장 형식·잠금 계약을 지킨다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AdminMaintenanceQuoteCorrectionPostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class AdminMaintenanceQuoteCorrectionPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);
    static final LocalDateTime RESPONDED = NOW.minusHours(2);
    static final LocalDateTime RECORDED = NOW.minusHours(1);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    AdminMaintenanceQuoteCorrectionRecorder maintenanceQuoteCorrectionRecorder;

    @Autowired
    AdminMaintenanceProcessingUpdater maintenanceProcessingUpdater;

    @Autowired
    MaintenanceRequestService maintenanceRequestService;

    @Autowired
    AdminMaintenanceQuoteCorrectionRepository history;

    @Autowired
    AdminMaintenanceQuoteOperationRepository quoteOperations;

    @Autowired
    EntityManager entityManager;

    @Autowired
    MaintenanceRequestRepository requests;

    @Autowired
    MaintenanceQuoteRepository quotes;

    @Autowired
    MaintenanceVendorRepository vendors;

    @Autowired
    UserRepository users;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    JdbcTemplate jdbc;

    Long owner, requestId, quoteId;

    @BeforeEach
    void setup() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        tx.executeWithoutResult(s -> {
            owner = users.save(User.builder()
                            .email(UUID.randomUUID() + "@correction.test")
                            .provider(OAuthProvider.GOOGLE)
                            .userStatus(UserStatus.VERIFIED)
                            .build())
                    .getUserId();
            MaintenanceVendor vendor = vendors.save(
                    MaintenanceEntityFixtures.activeVendor("정정 업체", List.of(MaintenanceCategory.CLEANING)));
            MaintenanceRequest request = MaintenanceRequest.createDraft(
                    owner,
                    new MaintenanceDraftData(
                            null,
                            "서울",
                            null,
                            null,
                            null,
                            MaintenanceCategory.CLEANING,
                            "집 전체의 청소가 필요합니다",
                            MaintenanceTiming.ASAP,
                            List.of(vendor.getVendorId())));
            request.submit(NOW.minusHours(4));
            requestId = requests.save(request).getRequestId();
            quoteId = quotes.save(MaintenanceQuote.createPending(requestId, vendor.getVendorId(), vendor.getName()))
                    .getQuoteId();
        });
        // 사용자 제출 행에 운영자가 3시간 전 전달하고 1시간 전 회신을 기록한 상태를 관리자 매핑으로 만든다.
        tx.executeWithoutResult(s -> {
            AdminMaintenanceRequestOperation request =
                    entityManager.find(AdminMaintenanceRequestOperation.class, requestId);
            AdminMaintenanceQuoteOperation quote = entityManager.find(AdminMaintenanceQuoteOperation.class, quoteId);
            request.startCollection(NOW.minusHours(3), NOW.minusHours(3));
            quote.recordDelivery(
                    NOW.minusHours(3),
                    MaintenanceDeliveryChannel.PHONE,
                    60L,
                    request.getSubmittedAt(),
                    NOW.minusHours(3));
            quote.recordResponse(response(100, 200), 61L, request.effectiveDeadline(), RECORDED);
        });
    }

    @Test
    void snapshotsRoundTripThroughJsonAndRetryPreservesOneRevisionAndOriginalAttribution() {
        AdminMaintenanceQuoteOperation original = quoteOperation();
        MaintenanceQuoteCorrectionData data = new MaintenanceQuoteCorrectionData(0, "  금액 입력 오류  ", response(300, 400));
        assertThat(maintenanceQuoteCorrectionRecorder.correct(70L, quoteId, data))
                .isEqualTo(requestId);
        AdminMaintenanceQuoteOperation corrected = quoteOperation();
        assertThat(corrected.getRevision()).isEqualTo(1);
        assertThat(corrected.getCorrectedAt()).isEqualTo(NOW);
        assertThat(corrected.getMinAmount()).isEqualTo(300L);
        assertThat(corrected.getRecordedAt()).isEqualTo(original.getRecordedAt());
        assertThat(corrected.getRecordedByUserId()).isEqualTo(original.getRecordedByUserId());
        assertThat(corrected.getSentAt()).isEqualTo(original.getSentAt());
        assertThat(corrected.getSentByUserId()).isEqualTo(original.getSentByUserId());
        assertThat(corrected.getDeliveryChannel()).isEqualTo(original.getDeliveryChannel());
        List<AdminMaintenanceQuoteCorrectionHistory> entries = entries();
        assertThat(entries).hasSize(1);
        AdminMaintenanceQuoteCorrectionHistory entry = entries.getFirst();
        assertThat(entry.getBeforeResponse()).isEqualTo(response(100, 200));
        assertThat(entry.getAfterResponse()).isEqualTo(response(300, 400));
        assertThat(entry.getReason()).isEqualTo("금액 입력 오류");
        assertThat(entry.getCorrectedByUserId()).isEqualTo(70L);
        assertThat(entry.getCorrectedAt()).isEqualTo(NOW);
        assertThat(jdbc.queryForObject(
                        "select jsonb_typeof(before_response) from maintenance_quote_corrections where quote_id=?",
                        String.class,
                        quoteId))
                .isEqualTo("object");
        // 저장 JSON은 Hibernate JSON 매퍼가 만든다. 날짜는 숫자 배열이고 null 회신 값도 키로 남는다.
        assertThat(jdbc.queryForObject(
                        "select before_response::text from maintenance_quote_corrections where quote_id=?",
                        String.class,
                        quoteId))
                .isEqualTo(snapshotJson(100, 200));
        assertThat(jdbc.queryForObject(
                        "select after_response::text from maintenance_quote_corrections where quote_id=?",
                        String.class,
                        quoteId))
                .isEqualTo(snapshotJson(300, 400));
        assertThat(jdbc.queryForObject(
                        "select available_dates::text from maintenance_quotes where quote_id=?", String.class, quoteId))
                .isEqualTo("[[2026, 9, 20], [2026, 9, 21]]");
        maintenanceQuoteCorrectionRecorder.correct(99L, quoteId, data);
        AdminMaintenanceQuoteCorrectionHistory retried = entries().getFirst();
        assertThat(retried.getCorrectionId()).isEqualTo(entry.getCorrectionId());
        assertThat(retried.getCorrectedByUserId()).isEqualTo(70L);
        assertThat(retried.getCorrectedAt()).isEqualTo(NOW);
        assertThat(historyCount()).isEqualTo(1);
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail published =
                maintenanceRequestService.quote(owner, quoteId);
        assertThat(published.revision()).isEqualTo(1);
        assertThat(published.correctedAt()).isEqualTo(NOW);
        assertThat(published.totalMinAmount()).isEqualTo(330L);
        assertThat(published.totalMaxAmount()).isEqualTo(450L);
    }

    @Test
    void competingCorrectionsOfSameRevisionCommitOneMatchingSnapshotOnly() throws Exception {
        List<Throwable> results = race(
                () -> maintenanceQuoteCorrectionRecorder.correct(
                        70L, quoteId, new MaintenanceQuoteCorrectionData(0, "가 정정", response(300, 400))),
                () -> maintenanceQuoteCorrectionRecorder.correct(
                        71L, quoteId, new MaintenanceQuoteCorrectionData(0, "나 정정", response(500, 600))));
        assertThat(results.stream().filter(e -> e == null).count()).isEqualTo(1);
        Throwable failure = results.stream().filter(e -> e != null).findFirst().orElseThrow();
        assertThat(failure).isInstanceOf(AdminException.class);
        assertThat(((AdminException) failure).getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        AdminMaintenanceQuoteOperation quote = quoteOperation();
        AdminMaintenanceQuoteCorrectionHistory entry = entries().getFirst();
        assertThat(quote.getRevision()).isEqualTo(1);
        assertThat(historyCount()).isEqualTo(1);
        assertThat(entry.getBeforeResponse()).isEqualTo(response(100, 200));
        assertThat(entry.getAfterResponse()).isEqualTo(quote.responseData());
        if (results.getFirst() == null) {
            assertThat(quote.getMinAmount()).isEqualTo(300L);
            assertThat(entry.getCorrectedByUserId()).isEqualTo(70L);
        } else {
            assertThat(quote.getMinAmount()).isEqualTo(500L);
            assertThat(entry.getCorrectedByUserId()).isEqualTo(71L);
        }
    }

    @Test
    void historyInsertFailureRollsBackQuoteRevisionAndContents() {
        jdbc.execute(
                "alter table maintenance_quote_corrections add constraint test_correction_failure check (quote_id <> "
                        + quoteId + ")");
        try {
            assertThatThrownBy(() -> maintenanceQuoteCorrectionRecorder.correct(
                            70L, quoteId, new MaintenanceQuoteCorrectionData(0, "저장 실패 검증", response(300, 400))))
                    .isInstanceOf(DataIntegrityViolationException.class);
            AdminMaintenanceQuoteOperation unchanged = quoteOperation();
            assertThat(unchanged.getRevision()).isZero();
            assertThat(unchanged.getCorrectedAt()).isNull();
            assertThat(unchanged.responseData()).isEqualTo(response(100, 200));
            assertThat(historyCount()).isZero();
        } finally {
            jdbc.execute("alter table maintenance_quote_corrections drop constraint test_correction_failure");
        }
    }

    @Test
    void correctionsAfterManualCloseCanChangeReplyTypeWithoutReopeningRequest() {
        new TransactionTemplate(manager)
                .executeWithoutResult(s -> requests.findById(requestId)
                        .orElseThrow()
                        .close(MaintenanceCloseReason.MANUAL, NOW.minusMinutes(30)));
        MaintenanceQuoteResponse declined = new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.DECLINED,
                null,
                RESPONDED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                "작업 불가로 회신",
                "PRIVATE_DECLINE");
        maintenanceQuoteCorrectionRecorder.correct(
                70L, quoteId, new MaintenanceQuoteCorrectionData(0, "다른 업체 회신을 잘못 입력", declined));
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(detail.request().closeReason()).isEqualTo(ExternalMaintenanceCloseReason.MANUAL);
        assertThat(detail.counts().receivedCount()).isZero();
        assertThat(detail.counts().declinedCount()).isEqualTo(1);
        assertThat(detail.quotes().getFirst().minAmount()).isNull();
        maintenanceQuoteCorrectionRecorder.correct(
                71L, quoteId, new MaintenanceQuoteCorrectionData(1, "원본 견적 재확인", response(500, 600)));
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail restored =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(restored.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(restored.counts().receivedCount()).isEqualTo(1);
        assertThat(restored.counts().declinedCount()).isZero();
        assertThat(restored.quotes().getFirst().declineReason()).isNull();
        assertThat(restored.quotes().getFirst().revision()).isEqualTo(2);
        assertThat(historyCount()).isEqualTo(2);
    }

    @Test
    void staleRevisionChangedRetryAndUnchangedPayloadCannotOverwriteHistory() {
        maintenanceQuoteCorrectionRecorder.correct(
                70L, quoteId, new MaintenanceQuoteCorrectionData(0, "입력 오류", response(300, 400)));
        for (MaintenanceQuoteCorrectionData invalid : List.of(
                new MaintenanceQuoteCorrectionData(0, "다른 사유", response(300, 400)),
                new MaintenanceQuoteCorrectionData(0, "입력 오류", response(500, 600)),
                new MaintenanceQuoteCorrectionData(1, "변경 없음", response(300, 400)),
                new MaintenanceQuoteCorrectionData(2, "미래 버전", response(500, 600)))) {
            assertThatThrownBy(() -> maintenanceQuoteCorrectionRecorder.correct(71L, quoteId, invalid))
                    .isInstanceOf(AdminException.class)
                    .extracting("errorCode")
                    .isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        }
        assertThat(quotes.findById(quoteId).orElseThrow().getRevision()).isEqualTo(1);
        assertThat(historyCount()).isEqualTo(1);
    }

    @Test
    void requestRejectionBlocksCorrectionEvenWhenOriginalQuoteWasPreserved() {
        maintenanceProcessingUpdater.changeRequest(
                70L,
                requestId,
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, "접수 오류", null));
        assertThat(quotes.findById(quoteId).orElseThrow().getStatus()).isEqualTo(MaintenanceQuoteStatus.RECEIVED);
        assertThatThrownBy(() -> maintenanceQuoteCorrectionRecorder.correct(
                        71L, quoteId, new MaintenanceQuoteCorrectionData(0, "입력 오류", response(300, 400))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        assertThat(historyCount()).isZero();
    }

    @Test
    void correctedResponseTimeCannotPretendOriginalRegistrationHappenedLater() {
        MaintenanceQuoteResponse later = response(300, 400, RECORDED.plusMinutes(1));
        assertThatThrownBy(() -> maintenanceQuoteCorrectionRecorder.correct(
                        70L, quoteId, new MaintenanceQuoteCorrectionData(0, "회신 시각 수정", later)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.MAINTENANCE_VALIDATION_FAILED);
        assertThat(historyCount()).isZero();
        assertThat(quotes.findById(quoteId).orElseThrow().getRespondedAt()).isEqualTo(RESPONDED);
    }

    @Test
    void inactiveRequestOwnerCannotHaveQuoteCorrected() {
        new TransactionTemplate(manager)
                .executeWithoutResult(s -> users.findById(owner).orElseThrow().markDeleted(NOW));
        assertThatThrownBy(() -> maintenanceQuoteCorrectionRecorder.correct(
                        70L, quoteId, new MaintenanceQuoteCorrectionData(0, "입력 오류", response(300, 400))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        assertThat(historyCount()).isZero();
    }

    AdminMaintenanceQuoteOperation quoteOperation() {
        return quoteOperations.findByQuoteIdAndDeletedAtIsNull(quoteId).orElseThrow();
    }

    List<AdminMaintenanceQuoteCorrectionHistory> entries() {
        return history.findByQuoteIdAndDeletedAtIsNullOrderByRevisionDesc(quoteId, PageRequest.of(0, 10))
                .getContent();
    }

    int historyCount() {
        return jdbc.queryForObject(
                "select count(*) from maintenance_quote_corrections where quote_id=?", Integer.class, quoteId);
    }

    MaintenanceQuoteResponse response(long min, long max) {
        return response(min, max, RESPONDED);
    }

    /** PostgreSQL jsonb가 키를 정렬한 정정 전후 회신의 저장 문자열이다. */
    static String snapshotJson(long min, long max) {
        return "{\"status\": \"RECEIVED\", \"maxAmount\": " + max + ", \"minAmount\": " + min
                + ", \"quoteType\": \"RANGE\", \"conditions\": \"부가세 포함\", \"respondedAt\": [2026, 9, 17, 12, 0],"
                + " \"operatorNote\": \"PRIVATE_NOTE\", \"travelFeeMax\": 20, \"travelFeeMin\": 10,"
                + " \"declineReason\": null, \"availableDates\": [[2026, 9, 20], [2026, 9, 21]],"
                + " \"materialsFeeMax\": 30, \"materialsFeeMin\": 20, \"travelFeeIncluded\": false,"
                + " \"materialsFeeIncluded\": false}";
    }

    MaintenanceQuoteResponse response(long min, long max, LocalDateTime respondedAt) {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                respondedAt,
                min,
                max,
                false,
                10L,
                20L,
                false,
                20L,
                30L,
                List.of(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21)),
                "부가세 포함",
                null,
                "PRIVATE_NOTE");
    }

    List<Throwable> race(Runnable first, Runnable second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<Throwable> a = () -> runTogether(barrier, first);
            Callable<Throwable> b = () -> runTogether(barrier, second);
            java.util.concurrent.Future<Throwable> f = executor.submit(a);
            java.util.concurrent.Future<Throwable> g = executor.submit(b);
            return Arrays.asList(f.get(20, TimeUnit.SECONDS), g.get(20, TimeUnit.SECONDS));
        }
    }

    Throwable runTogether(CyclicBarrier barrier, Runnable action) throws Exception {
        barrier.await(10, TimeUnit.SECONDS);
        try {
            action.run();
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(
            basePackageClasses = {
                MaintenanceRequest.class,
                User.class,
                Property.class,
                AdminMaintenanceRequestOperation.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {MaintenanceRequestRepository.class, UserRepository.class, PropertyRepository.class})
    @Import({
        com.landy.admin.fixture.AdminMaintenanceQueryRepositoryTestConfiguration.class,
        com.landy.core.maintenance.implementation.MaintenanceRequestManager.class,
        AdminMaintenanceOperationTargetLoader.class,
        AdminMaintenanceQuoteCorrectionRecorder.class,
        AdminMaintenanceProcessingUpdater.class,
        MaintenanceRequestService.class,
        MaintenanceRequestReader.class
    })
    static class App {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
        }

        /** 관리자 작업과 관리자 엔티티 감사도 core와 같은 고정 시각을 쓴다. */
        @Bean(name = AdminClockConfig.ADMIN_CLOCK, defaultCandidate = false)
        Clock adminClock() {
            return Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
        }

        @Bean
        MaintenancePhotoManager photoMetadata() {
            return mock(MaintenancePhotoManager.class);
        }
    }
}
