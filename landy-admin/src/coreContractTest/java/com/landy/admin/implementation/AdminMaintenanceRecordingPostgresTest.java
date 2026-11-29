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
import java.util.Objects;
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
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.ObjectMapper;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.core.fixture.MaintenanceCommandFixtures;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.application.MaintenanceRequestService;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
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
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

/**
 * 운영자의 전달·회신·처리 기록이 관리자 매핑으로 실제 PostgreSQL을 왕복하고, 사용자 제출·마감과 같은 요청 행 잠금으로
 * 직렬화되며, 기록 결과를 사용자 경로가 그대로 읽는지 검증한다. 관리자와 사용자 경로는 데이터 모델만 공유하므로 이 테스트가
 * 저장 값·잠금 순서의 계약을 지킨다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AdminMaintenanceRecordingPostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class AdminMaintenanceRecordingPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    MaintenanceRequestService maintenanceRequestService;

    @Autowired
    AdminMaintenanceProcessingUpdater adminMaintenanceProcessingUpdater;

    @Autowired
    AdminMaintenanceQuoteRecorder adminMaintenanceQuoteRecorder;

    @Autowired
    AdminMaintenanceQuoteOperationRepository quoteOperations;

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
    EntityManager entityManager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper objectMapper;

    Long owner, requestId;
    List<Long> quoteIds;

    @BeforeEach
    void setup() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        owner = tx.execute(s -> users.save(User.builder()
                        .email(UUID.randomUUID() + "@processing.test")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId());
        List<Long> vendorIds = tx.execute(s -> List.of(
                vendors.save(MaintenanceEntityFixtures.activeVendor("업체 가", List.of(MaintenanceCategory.CLEANING)))
                        .getVendorId(),
                vendors.save(MaintenanceEntityFixtures.activeVendor("업체 나", List.of(MaintenanceCategory.CLEANING)))
                        .getVendorId()));
        requestId = maintenanceRequestService.create(
                owner,
                MaintenanceCommandFixtures.draft(new MaintenanceDraftData(
                        null,
                        "서울",
                        null,
                        null,
                        null,
                        MaintenanceCategory.CLEANING,
                        "이사 전 전체 청소가 필요합니다",
                        MaintenanceTiming.ASAP,
                        vendorIds)));
        maintenanceRequestService.submit(owner, requestId);
        quoteIds = maintenanceRequestService.detail(owner, requestId).quotes().stream()
                .map(q -> q.quoteId())
                .sorted()
                .toList();
    }

    @Test
    void landlordReadsEveryOperatorWrittenValueWithoutOperatorOnlyFields() throws Exception {
        Long sent = quoteIds.getFirst();
        Long pending = quoteIds.getLast();
        adminMaintenanceProcessingUpdater.changeRequest(
                70L,
                requestId,
                new MaintenanceProcessingUpdate(
                        AdminMaintenanceProcessingStatus.DELAYED, "현장 정보 확인", NOW.plusHours(72)));
        adminMaintenanceQuoteRecorder.recordDelivery(71L, sent, NOW, MaintenanceDeliveryChannel.SMS);
        adminMaintenanceProcessingUpdater.changeQuote(
                72L,
                pending,
                new MaintenanceProcessingUpdate(
                        AdminMaintenanceProcessingStatus.DELAYED, "업체 일정 확인", NOW.plusHours(80)));
        adminMaintenanceQuoteRecorder.recordResponse(
                73L,
                sent,
                new MaintenanceQuoteResponse(
                        AdminMaintenanceQuoteStatus.RECEIVED,
                        AdminMaintenanceQuoteType.RANGE,
                        NOW,
                        100_000L,
                        150_000L,
                        false,
                        10_000L,
                        20_000L,
                        true,
                        null,
                        null,
                        List.of(LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21)),
                        "부가세 별도",
                        null,
                        "운영 메모 비공개"));

        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.COLLECTING);
        assertThat(detail.request().collectionStartedAt()).isEqualTo(NOW);
        assertThat(detail.request().closesAt()).isEqualTo(NOW.plusHours(80));
        assertThat(detail.request().processingStatus()).isEqualTo(ExternalMaintenanceProcessingStatus.DELAYED);
        assertThat(detail.request().processingReason()).isEqualTo("현장 정보 확인");
        assertThat(detail.request().processingUpdatedAt()).isEqualTo(NOW);
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail answered = detail.quotes().stream()
                .filter(q -> q.quoteId().equals(sent))
                .findFirst()
                .orElseThrow();
        assertThat(answered.status()).isEqualTo(ExternalMaintenanceQuoteStatus.RECEIVED);
        assertThat(answered.quoteType()).isEqualTo(ExternalMaintenanceQuoteType.RANGE);
        assertThat(answered.minAmount()).isEqualTo(100_000L);
        assertThat(answered.maxAmount()).isEqualTo(150_000L);
        assertThat(answered.travelFeeIncluded()).isFalse();
        assertThat(answered.travelFeeMin()).isEqualTo(10_000L);
        assertThat(answered.travelFeeMax()).isEqualTo(20_000L);
        assertThat(answered.materialsFeeIncluded()).isTrue();
        assertThat(answered.materialsFeeMin()).isNull();
        assertThat(answered.totalMinAmount()).isEqualTo(110_000L);
        assertThat(answered.totalMaxAmount()).isEqualTo(170_000L);
        assertThat(answered.availableDates()).containsExactly(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21));
        assertThat(answered.conditions()).isEqualTo("부가세 별도");
        assertThat(answered.declineReason()).isNull();
        assertThat(answered.sentAt()).isEqualTo(NOW);
        assertThat(answered.respondedAt()).isEqualTo(NOW);
        assertThat(answered.recordedAt()).isEqualTo(NOW);
        assertThat(answered.processingStatus()).isNull();
        assertThat(answered.revision()).isZero();
        assertThat(answered.correctedAt()).isNull();
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail delayed = detail.quotes().stream()
                .filter(q -> q.quoteId().equals(pending))
                .findFirst()
                .orElseThrow();
        assertThat(delayed.status()).isEqualTo(ExternalMaintenanceQuoteStatus.PENDING_DISPATCH);
        assertThat(delayed.processingStatus()).isEqualTo(ExternalMaintenanceProcessingStatus.DELAYED);
        assertThat(delayed.processingReason()).isEqualTo("업체 일정 확인");
        assertThat(delayed.processingUpdatedAt()).isEqualTo(NOW);
        assertThat(detail.counts().targetCount()).isEqualTo(2);
        assertThat(detail.counts().receivedCount()).isEqualTo(1);
        assertThat(detail.counts().pricedQuoteCount()).isEqualTo(1);
        assertThat(detail.counts().pendingDispatchCount()).isEqualTo(1);
        assertThat(detail.counts().delayedCount()).isEqualTo(1);
        assertThat(maintenanceRequestService.comparison(owner, requestId).quotes())
                .contains(answered);
        // 업체 연락·기록자·전달 방법·운영 메모·처리 입력 기한은 관리자만 본다.
        assertThat(objectMapper.writeValueAsString(detail))
                .doesNotContain(
                        "운영 메모 비공개",
                        "operatorNote",
                        "sentByUserId",
                        "deliveryChannel",
                        "recordedByUserId",
                        "entrySource",
                        "processingUpdatedByUserId",
                        "processingClosesAt");
    }

    @Test
    void requestDelayRetrySurvivesReloadAfterDeliveryExtendsTheCommonDeadline() {
        MaintenanceProcessingUpdate original = new MaintenanceProcessingUpdate(
                AdminMaintenanceProcessingStatus.DELAYED,
                "담당 확인",
                NOW.plusHours(1).plusNanos(123456789));
        adminMaintenanceProcessingUpdater.changeRequest(70L, requestId, original);
        adminMaintenanceQuoteRecorder.recordDelivery(71L, quoteIds.getFirst(), NOW, MaintenanceDeliveryChannel.PHONE);

        adminMaintenanceProcessingUpdater.changeRequest(99L, requestId, original);

        AdminMaintenanceRequestOperation request = requestOperation(requestId);
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusHours(48));
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(70L);
        assertThat(request.getProcessingUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void quoteDelayRetrySurvivesReloadAfterAnotherVendorExtendsTheCommonDeadline() {
        Long quoteId = quoteIds.getFirst();
        MaintenanceProcessingUpdate original = new MaintenanceProcessingUpdate(
                AdminMaintenanceProcessingStatus.DELAYED,
                "담당 확인",
                NOW.plusHours(1).plusNanos(123456789));
        adminMaintenanceProcessingUpdater.changeQuote(70L, quoteId, original);
        adminMaintenanceQuoteRecorder.recordDelivery(71L, quoteId, NOW, MaintenanceDeliveryChannel.PHONE);
        adminMaintenanceProcessingUpdater.changeQuote(
                72L,
                quoteIds.getLast(),
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "다른 업체 확인", NOW.plusDays(4)));

        adminMaintenanceProcessingUpdater.changeQuote(99L, quoteId, original);

        AdminMaintenanceQuoteOperation quote = quoteOperation(quoteId);
        assertThat(requests.findById(requestId).orElseThrow().getClosesAt()).isEqualTo(NOW.plusDays(4));
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(70L);
        assertThat(quote.getProcessingUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void extendedDeadlineBeforeFirstDeliverySurvivesJpaRoundtripAndReplyAppearsImmediately() {
        LocalDateTime firstDeadline = NOW.plusHours(72);
        adminMaintenanceProcessingUpdater.changeRequest(
                70L,
                requestId,
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "현장 정보 확인", firstDeadline));
        MaintenanceRequest beforeDelivery = requests.findById(requestId).orElseThrow();
        assertThat(beforeDelivery.getCollectionStartedAt()).isNull();
        assertThat(beforeDelivery.getClosesAt()).isEqualTo(firstDeadline);
        assertThat(requestOperation(requestId).getProcessingUpdatedByUserId()).isEqualTo(70L);
        Long quoteId = quoteIds.getFirst();
        adminMaintenanceQuoteRecorder.recordDelivery(70L, quoteId, NOW, MaintenanceDeliveryChannel.PHONE);
        assertThat(requests.findById(requestId).orElseThrow().getClosesAt()).isEqualTo(firstDeadline);
        LocalDateTime secondDeadline = NOW.plusHours(96);
        adminMaintenanceProcessingUpdater.changeQuote(
                71L,
                quoteId,
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "업체 일정 확인", secondDeadline));
        assertThat(requests.findById(requestId).orElseThrow().getClosesAt()).isEqualTo(secondDeadline);
        assertThat(quotes.findById(quoteId).orElseThrow().getProcessingStatus())
                .isEqualTo(MaintenanceProcessingStatus.DELAYED);
        assertThat(maintenanceRequestService.detail(owner, requestId).counts().delayedCount())
                .isEqualTo(1);
        adminMaintenanceProcessingUpdater.changeQuote(
                72L, quoteId, new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.WAITING, null, null));
        assertThat(requests.findById(requestId).orElseThrow().getClosesAt()).isEqualTo(secondDeadline);
        adminMaintenanceQuoteRecorder.recordResponse(73L, quoteId, response(100L, NOW));
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.counts().receivedCount()).isEqualTo(1);
        assertThat(detail.counts().pendingCount()).isEqualTo(1);
        assertThat(detail.counts().delayedCount()).isZero();
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail published = detail.quotes().stream()
                .filter(q -> q.quoteId().equals(quoteId))
                .findFirst()
                .orElseThrow();
        assertThat(published.minAmount()).isEqualTo(100L);
        assertThat(published.processingStatus()).isNull();
        assertThat(maintenanceRequestService.comparison(owner, requestId).quotes())
                .contains(published);
    }

    @Test
    void requestRejectionAndReplySerializeWithoutLostPublishedQuoteOrPartialCascade() throws Exception {
        Long quoteId = quoteIds.getFirst();
        adminMaintenanceQuoteRecorder.recordDelivery(70L, quoteId, NOW, MaintenanceDeliveryChannel.PHONE);
        List<Throwable> results = race(
                () -> adminMaintenanceProcessingUpdater.changeRequest(
                        71L,
                        requestId,
                        new MaintenanceProcessingUpdate(
                                AdminMaintenanceProcessingStatus.REJECTED, "요청 범위 확인 불가", null)),
                () -> adminMaintenanceQuoteRecorder.recordResponse(72L, quoteId, response(100L, NOW)));
        assertThat(results.getFirst()).isNull();
        if (results.getLast() != null) assertThat(results.getLast()).isInstanceOf(AdminException.class);
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(detail.request().closeReason()).isEqualTo(ExternalMaintenanceCloseReason.REJECTED);
        assertThat(detail.request().processingStatus()).isEqualTo(ExternalMaintenanceProcessingStatus.REJECTED);
        assertThat(detail.counts().pendingCount()).isZero();
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail raced = detail.quotes().stream()
                .filter(q -> q.quoteId().equals(quoteId))
                .findFirst()
                .orElseThrow();
        if (results.getLast() == null) {
            assertThat(raced.status()).isEqualTo(ExternalMaintenanceQuoteStatus.RECEIVED);
            assertThat(raced.minAmount()).isEqualTo(100L);
            assertThat(detail.counts().receivedCount()).isEqualTo(1);
            assertThat(detail.counts().rejectedCount()).isEqualTo(1);
        } else {
            assertThat(raced.processingStatus()).isEqualTo(ExternalMaintenanceProcessingStatus.REJECTED);
            assertThat(detail.counts().receivedCount()).isZero();
            assertThat(detail.counts().rejectedCount()).isEqualTo(2);
        }
        com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail untouched = detail.quotes().stream()
                .filter(q -> !q.quoteId().equals(quoteId))
                .findFirst()
                .orElseThrow();
        assertThat(untouched.status()).isEqualTo(ExternalMaintenanceQuoteStatus.CLOSED);
        assertThat(untouched.processingReason()).isEqualTo("요청 범위 확인 불가");
    }

    @Test
    void concurrentDifferentRepliesProduceOneConflictAndPreserveFirstCommittedPayload() throws Exception {
        long q = quoteIds.getFirst();
        adminMaintenanceQuoteRecorder.recordDelivery(70L, q, NOW, MaintenanceDeliveryChannel.PHONE);
        List<Throwable> outcomes = race(
                () -> adminMaintenanceQuoteRecorder.recordResponse(71L, q, response(100L, NOW)),
                () -> adminMaintenanceQuoteRecorder.recordResponse(72L, q, response(200L, NOW)));
        assertThat(outcomes.stream().filter(Objects::isNull)).hasSize(1);
        assertThat(outcomes.stream().filter(Objects::nonNull).toList().getFirst())
                .isInstanceOf(AdminException.class);
        AdminMaintenanceQuoteOperation saved = quoteOperation(q);
        assertThat(saved.getMinAmount()).isIn(100L, 200L);
        assertThat(saved.getRecordedByUserId()).isEqualTo(saved.getMinAmount() == 100L ? 71L : 72L);
        adminMaintenanceQuoteRecorder.recordResponse(99L, q, response(saved.getMinAmount(), NOW));
        assertThat(quoteOperation(q).getRecordedByUserId()).isEqualTo(saved.getRecordedByUserId());
    }

    @Test
    void userCloseAndOperatorReplySerializeWithoutReopeningOrLosingTimelyReply() throws Exception {
        long q = quoteIds.getFirst();
        adminMaintenanceQuoteRecorder.recordDelivery(70L, q, NOW, MaintenanceDeliveryChannel.PHONE);
        assertThat(race(
                        () -> maintenanceRequestService.close(owner, requestId),
                        () -> adminMaintenanceQuoteRecorder.recordResponse(71L, q, response(100L, NOW))))
                .allMatch(Objects::isNull);
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(detail.request().closedAt()).isEqualTo(NOW);
        assertThat(detail.counts().receivedCount()).isEqualTo(1);
        assertThat(detail.counts().pendingCount()).isZero();
    }

    @Test
    void lateEntryAfterManualCloseUsesActualCutoffAndPreservesClosedState() {
        // 3시간 전 두 업체에 전달하고 2시간 전 임대인이 마감한 행이다.
        jdbc.update(
                "update maintenance_requests set submitted_at=?, collection_started_at=?, closes_at=?, status='CLOSED',"
                        + " close_reason='MANUAL', closed_at=?, processing_status=null where request_id=?",
                NOW.minusHours(4),
                NOW.minusHours(3),
                NOW.plusHours(45),
                NOW.minusHours(2),
                requestId);
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE', status='CLOSED',"
                        + " processing_status=null where request_id=?",
                NOW.minusHours(3),
                requestId);
        adminMaintenanceQuoteRecorder.recordResponse(71L, quoteIds.getFirst(), response(100L, NOW.minusHours(2)));
        assertThatThrownBy(() -> adminMaintenanceQuoteRecorder.recordResponse(
                        72L, quoteIds.getLast(), response(100L, NOW.minusHours(1))))
                .isInstanceOf(AdminException.class);
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(detail.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(detail.request().closedAt()).isEqualTo(NOW.minusHours(2));
        assertThat(detail.counts().receivedCount()).isEqualTo(1);
    }

    @Test
    void expiredRequestIsClosedAtPlannedCutoffBeforeAnIdenticalDeliveryRetryIsAccepted() {
        Long quoteId = quoteIds.getFirst();
        // 50시간 전 제출·49시간 전 전달로 기한이 한 시간 전에 지났지만 만료 배치는 아직 실행되지 않은 행이다.
        jdbc.update(
                "update maintenance_requests set submitted_at=?, collection_started_at=?, closes_at=?, status='COLLECTING',"
                        + " processing_status='DELAYED', processing_reason='확인 중', processing_updated_by_user_id=69"
                        + " where request_id=?",
                NOW.minusHours(50),
                NOW.minusHours(49),
                NOW.minusHours(1),
                requestId);
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE', status='WAITING'"
                        + " where quote_id=?",
                NOW.minusHours(49),
                quoteId);

        adminMaintenanceQuoteRecorder.recordDelivery(
                71L, quoteId, NOW.minusHours(49), MaintenanceDeliveryChannel.PHONE);
        assertThatThrownBy(() -> adminMaintenanceQuoteRecorder.recordDelivery(
                        72L, quoteIds.getLast(), NOW.minusHours(2), MaintenanceDeliveryChannel.PHONE))
                .isInstanceOf(AdminException.class);

        // 전달 재시도 트랜잭션이 기한 종료를 함께 저장한다. 사용자 경로는 이 행을 정기 만료와 같은 기한 종료로 읽는다.
        MaintenanceRequest request = requests.findById(requestId).orElseThrow();
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(MaintenanceCloseReason.DEADLINE);
        assertThat(request.getClosedAt()).isEqualTo(NOW.minusHours(1));
        assertThat(request.getProcessingStatus()).isNull();
        assertThat(requestOperation(requestId).getProcessingUpdatedByUserId()).isNull();
        assertThat(quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(requestId))
                .extracting(MaintenanceQuote::getStatus)
                .containsOnly(MaintenanceQuoteStatus.EXPIRED);
        assertThat(quoteOperation(quoteId).getSentByUserId()).isEqualTo(70L);
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail published =
                maintenanceRequestService.detail(owner, requestId);
        assertThat(published.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(published.request().closeReason()).isEqualTo(ExternalMaintenanceCloseReason.DEADLINE);
        assertThat(published.request().closedAt()).isEqualTo(NOW.minusHours(1));
        assertThat(published.request().processingStatus()).isNull();
        assertThat(published.quotes()).allSatisfy(q -> {
            assertThat(q.status()).isEqualTo(ExternalMaintenanceQuoteStatus.EXPIRED);
            assertThat(q.processingStatus()).isNull();
        });
        assertThat(published.counts().pendingCount()).isZero();
        // 만료 배치가 같은 행을 다시 마감해도 저장 값은 그대로다.
        new TransactionTemplate(manager)
                .executeWithoutResult(status -> requests.findActiveByRequestIdForUpdate(requestId)
                        .orElseThrow()
                        .close(MaintenanceCloseReason.DEADLINE, NOW));
        assertThat(requests.findById(requestId).orElseThrow().getClosedAt()).isEqualTo(NOW.minusHours(1));
    }

    @Test
    void identicalNanosecondInputRetriesAfterCommitKeepOriginalActorsAndMicrosecondTimes() {
        var tx = new TransactionTemplate(manager);
        var raw = LocalDateTime.of(2026, 9, 18, 14, 0, 0, 123456789);
        var expected = LocalDateTime.of(2026, 9, 18, 14, 0, 0, 123456000);
        var response = new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                raw.plusHours(1),
                100L,
                200L,
                true,
                null,
                null,
                true,
                null,
                null,
                List.of(LocalDate.of(2026, 9, 20)),
                null,
                null,
                "통화");
        // 사용자 제출은 제출 시각을 마이크로초로 맞춰 저장한다.
        Long quoteId = tx.execute(status -> {
            var request = requests.findActiveByRequestIdForUpdate(requestId).orElseThrow();
            org.springframework.test.util.ReflectionTestUtils.setField(request, "submittedAt", expected);
            return quoteIds.getFirst();
        });
        tx.executeWithoutResult(status -> {
            var request = entityManager.find(AdminMaintenanceRequestOperation.class, requestId);
            var quote = entityManager.find(AdminMaintenanceQuoteOperation.class, quoteId);
            request.startCollection(raw, raw);
            quote.recordDelivery(raw, MaintenanceDeliveryChannel.PHONE, 5L, request.getSubmittedAt(), raw);
            quote.recordResponse(response, 5L, request.effectiveDeadline(), raw.plusHours(2));
        });
        tx.executeWithoutResult(status -> requests.findActiveByRequestIdForUpdate(requestId)
                .orElseThrow()
                .close(MaintenanceCloseReason.MANUAL, raw.plusHours(3)));
        tx.executeWithoutResult(status -> {
            var request = entityManager.find(AdminMaintenanceRequestOperation.class, requestId);
            var quote = entityManager.find(AdminMaintenanceQuoteOperation.class, quoteId);
            quote.recordDelivery(raw, MaintenanceDeliveryChannel.PHONE, 9L, request.getSubmittedAt(), raw.plusHours(4));
            quote.recordResponse(response, 9L, request.effectiveDeadline(), raw.plusHours(4));
            assertThat(quote.getSentAt()).isEqualTo(expected);
            assertThat(quote.getRespondedAt()).isEqualTo(expected.plusHours(1));
            assertThat(quote.getRecordedAt()).isEqualTo(expected.plusHours(2));
            assertThat(quote.getSentByUserId()).isEqualTo(5L);
            assertThat(quote.getRecordedByUserId()).isEqualTo(5L);
            assertThat(request.getSubmittedAt()).isEqualTo(expected);
            assertThat(request.getCollectionStartedAt()).isEqualTo(expected);
            assertThat(request.getClosesAt()).isEqualTo(expected.plusHours(48));
            assertThat(request.getClosedAt()).isEqualTo(expected.plusHours(3));
        });
    }

    private AdminMaintenanceRequestOperation requestOperation(Long id) {
        return new TransactionTemplate(manager)
                .execute(status -> entityManager.find(AdminMaintenanceRequestOperation.class, id));
    }

    private AdminMaintenanceQuoteOperation quoteOperation(Long id) {
        return quoteOperations.findByQuoteIdAndDeletedAtIsNull(id).orElseThrow();
    }

    MaintenanceQuoteResponse response(long min, LocalDateTime at) {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                at,
                min,
                min + 10,
                true,
                null,
                null,
                true,
                null,
                null,
                List.of(),
                "공개 조건",
                null,
                "운영 메모 비공개");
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
        MaintenanceRequestManager.class,
        AdminMaintenanceOperationTargetLoader.class,
        AdminMaintenanceQuoteRecorder.class,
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
