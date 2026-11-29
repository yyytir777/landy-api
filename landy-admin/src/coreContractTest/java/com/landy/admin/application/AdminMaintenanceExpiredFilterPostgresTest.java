package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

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

import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.core.fixture.MaintenanceCommandFixtures;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.application.MaintenanceRequestService;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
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
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

/**
 * 기한이 지난 지연 요청이 만료 배치 전에도 공개 조회와 관리자 필터에서 종료로 보이는지 실제 PostgreSQL에서 검증한다. 만료 후보
 * 조회와 저장 마감은 landy-batch의 MaintenanceRequestExpiryPostgresTest가 검증한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AdminMaintenanceExpiredFilterPostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class AdminMaintenanceExpiredFilterPostgresTest {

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
    AdminMaintenanceQueryService admin;

    @Autowired
    JdbcTemplate jdbc;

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
                .toList();
    }

    @Test
    void delayedUndeliveredRequestExpiresInPublicViewsAndAdminFiltersBeforeTheScheduler() {
        List<Long> vendorIds = quoteIds.stream()
                .map(id -> quotes.findById(id).orElseThrow().getVendorId())
                .toList();
        TransactionTemplate tx = new TransactionTemplate(manager);
        Long expiredId = tx.execute(s -> {
            MaintenanceRequest request = MaintenanceRequest.createDraft(
                    owner,
                    new MaintenanceDraftData(
                            null,
                            "서울",
                            null,
                            null,
                            null,
                            MaintenanceCategory.CLEANING,
                            "작업 범위를 확인해야 하는 요청입니다",
                            MaintenanceTiming.ASAP,
                            vendorIds));
            request.submit(NOW.minusDays(3));
            Long id = requests.save(request).getRequestId();
            quotes.save(MaintenanceQuote.createPending(id, vendorIds.getFirst(), "시간 소요 업체"));
            quotes.save(MaintenanceQuote.createPending(id, vendorIds.getLast(), "기존 대기 업체"));
            return id;
        });
        // 이틀 전 운영자가 첫 전달 전에 공통 기한을 지금으로 늘린 지연 처리를 요청과 한 업체에 기록한 상태다.
        jdbc.update(
                "update maintenance_requests set closes_at=?, processing_status='DELAYED', processing_reason='사전 확인',"
                        + " processing_closes_at=?, processing_updated_at=?, processing_updated_by_user_id=70"
                        + " where request_id=?",
                NOW,
                NOW,
                NOW.minusDays(2),
                expiredId);
        jdbc.update(
                "update maintenance_quotes set processing_status='DELAYED', processing_reason='사전 확인',"
                        + " processing_closes_at=?, processing_updated_at=?, processing_updated_by_user_id=70"
                        + " where request_id=? and vendor_id=?",
                NOW,
                NOW.minusDays(2),
                expiredId,
                vendorIds.getFirst());
        // Legacy/bulk-created unanswered rows may store NULL and project to WAITING only while open.
        jdbc.update(
                "update maintenance_quotes set processing_status=null where request_id=? and vendor_id=?",
                expiredId,
                vendorIds.getLast());
        MaintenanceRequest stored = requests.findById(expiredId).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(MaintenanceRequestStatus.SUBMITTED);
        assertThat(stored.getCollectionStartedAt()).isNull();
        assertThat(stored.getProcessingStatus()).isEqualTo(MaintenanceProcessingStatus.DELAYED);

        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail projected =
                maintenanceRequestService.detail(owner, expiredId);
        assertThat(projected.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
        assertThat(projected.request().closeReason()).isEqualTo(ExternalMaintenanceCloseReason.DEADLINE);
        assertThat(projected.request().processingStatus()).isNull();
        assertThat(projected.request().processingReason()).isNull();
        assertThat(projected.request().processingUpdatedAt()).isNull();
        assertThat(projected.counts().pendingCount()).isZero();
        assertThat(projected.counts().delayedCount()).isZero();
        assertThat(projected.quotes()).allSatisfy(q -> {
            assertThat(q.status()).isEqualTo(ExternalMaintenanceQuoteStatus.EXPIRED);
            assertThat(q.processingStatus()).isNull();
            assertThat(q.processingReason()).isNull();
            assertThat(q.processingUpdatedAt()).isNull();
        });
        assertThat(admin.list(null, null, AdminMaintenanceProcessingStatus.WAITING, null, null, null, null, 1, 100)
                        .requests())
                .extracting(r -> r.requestId())
                .contains(requestId);
        assertThat(admin.list(null, null, null, AdminMaintenanceProcessingStatus.WAITING, null, null, null, 1, 100)
                        .requests())
                .extracting(r -> r.requestId())
                .contains(requestId);
        for (AdminMaintenanceProcessingStatus status :
                List.of(AdminMaintenanceProcessingStatus.WAITING, AdminMaintenanceProcessingStatus.DELAYED)) {
            assertThat(admin.list(null, null, status, null, null, null, null, 1, 100)
                            .requests())
                    .extracting(r -> r.requestId())
                    .doesNotContain(expiredId);
            assertThat(admin.list(null, null, null, status, null, null, null, 1, 100)
                            .requests())
                    .extracting(r -> r.requestId())
                    .doesNotContain(expiredId);
        }
        // Effective reads must not have performed the scheduler's writes.
        assertThat(requests.findById(expiredId).orElseThrow().getStatus())
                .isEqualTo(MaintenanceRequestStatus.SUBMITTED);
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
        com.landy.admin.implementation.AdminMaintenanceCorrectionReader.class,
        com.landy.admin.implementation.AdminMaintenanceQuoteAccessValidator.class,
        MaintenanceRequestService.class,
        MaintenanceRequestManager.class,
        MaintenanceRequestReader.class,
        AdminMaintenanceQueryService.class,
        com.landy.admin.implementation.AdminMaintenanceDetailReader.class,
        com.landy.admin.implementation.AdminMaintenanceListReader.class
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
