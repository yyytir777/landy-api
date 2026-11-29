package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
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
import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminMaintenanceOperationTargetLoader;
import com.landy.admin.implementation.AdminMaintenanceQuoteRecorder;
import com.landy.core.fixture.MaintenanceCommandFixtures;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.application.MaintenanceRequestService;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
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
import com.landy.usecases.global.exception.BusinessException;

/**
 * 관리자 집수리 조회가 사용자 경로의 제출·마감과 동시에 실행되어도 부모·견적·건수를 한 스냅샷에서 읽는지 실제 PostgreSQL에서
 * 검증한다. 사용자 경로의 공개 조회는 core가 검증한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AdminMaintenanceSnapshotPostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class AdminMaintenanceSnapshotPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Autowired
    MaintenanceRequestService maintenanceRequestService;

    @Autowired
    AdminMaintenanceQuoteRecorder adminMaintenanceQuoteRecorder;

    @Autowired
    AdminMaintenanceQueryService admin;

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
    QueryGate queryGate;

    @Autowired
    JdbcTemplate jdbc;

    Long owner, id;

    @BeforeEach
    void setup() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        owner = tx.execute(s -> users.save(User.builder()
                        .email(UUID.randomUUID() + "@test.com")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId());
        List<Long> ids = tx.execute(s -> {
            MaintenanceVendor a =
                    vendors.save(MaintenanceEntityFixtures.activeVendor("가", List.of(MaintenanceCategory.CLEANING)));
            MaintenanceVendor b =
                    vendors.save(MaintenanceEntityFixtures.activeVendor("나", List.of(MaintenanceCategory.CLEANING)));
            return List.of(a.getVendorId(), b.getVendorId());
        });
        id = maintenanceRequestService.create(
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
                        ids)));
    }

    @Test
    void adminExistsFiltersCountRequestsOnceAndApplyDeadlineBeforeScheduler() {
        maintenanceRequestService.submit(owner, id);
        com.landy.admin.application.dto.AdminMaintenanceListResponse active =
                admin.list(null, AdminMaintenanceQuoteStatus.PENDING_DISPATCH, null, null, null, null, null, 1, 100);
        assertThat(active.requests().stream().filter(r -> r.requestId().equals(id)))
                .hasSize(1);
        // 사흘 전 제출, 49시간 전 첫 전달로 기한이 이미 지났지만 만료 배치는 아직 실행되지 않은 행이다.
        jdbc.update(
                "update maintenance_requests set submitted_at=?, collection_started_at=?, closes_at=?, status='COLLECTING' where request_id=?",
                NOW.minusDays(3),
                NOW.minusHours(49),
                NOW.minusHours(1),
                id);
        com.landy.admin.application.dto.AdminMaintenanceListResponse expired = admin.list(
                AdminMaintenanceRequestStatus.CLOSED,
                AdminMaintenanceQuoteStatus.EXPIRED,
                null,
                null,
                AdminMaintenanceCategory.CLEANING,
                NOW.minusDays(4),
                NOW.minusDays(2),
                1,
                1);
        assertThat(expired.totalElements()).isEqualTo(1);
        assertThat(expired.page()).isEqualTo(1);
        assertThat(expired.requests().getFirst().requestId()).isEqualTo(id);
        assertThat(expired.requests().getFirst().counts().pendingCount()).isZero();
        assertThat(admin.list(
                                AdminMaintenanceRequestStatus.CLOSED,
                                AdminMaintenanceQuoteStatus.EXPIRED,
                                null,
                                null,
                                AdminMaintenanceCategory.CLEANING,
                                NOW.minusDays(4),
                                NOW.minusDays(2),
                                2,
                                1)
                        .requests())
                .isEmpty();
        assertThat(requests.findById(id).orElseThrow().getStatus()).isEqualTo(MaintenanceRequestStatus.COLLECTING);
    }

    @Test
    void deletedOwnerCannotCreateDraftOrBeExposedToAdmin() {
        maintenanceRequestService.submit(owner, id);
        new TransactionTemplate(manager)
                .executeWithoutResult(s -> users.findById(owner).orElseThrow().markDeleted(NOW));
        assertThatThrownBy(() -> maintenanceRequestService.create(
                        owner,
                        MaintenanceCommandFixtures.draft(
                                new MaintenanceDraftData(null, null, null, null, null, null, null, null, null))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> admin.detail(id)).isInstanceOf(AdminException.class);
        assertThat(admin.list(null, null, null, null, null, null, null, 1, 100).requests())
                .noneMatch(r -> r.requestId().equals(id));
    }

    @Test
    void adminDetailKeepsParentAndQuotesInOneSnapshotDuringClose() throws Exception {
        startWaiting();
        com.landy.admin.application.dto.AdminMaintenanceDetail before = interleave(
                this::isQuoteBatch, () -> admin.detail(id), () -> maintenanceRequestService.close(owner, id));
        assertThat(before.request().status()).isEqualTo(AdminMaintenanceRequestStatus.COLLECTING);
        assertThat(before.quotes()).anyMatch(q -> q.quote().status() == AdminMaintenanceQuoteStatus.WAITING);
        assertThat(before.counts().pendingCount()).isEqualTo(2);
        assertThat(admin.detail(id).request().status()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
    }

    @Test
    void adminWaitingFilterAndQuoteCountsUseTheSameSnapshot() throws Exception {
        long quoteId = startWaiting();
        com.landy.admin.application.dto.AdminMaintenanceListResponse before = interleave(
                this::isQuoteBatch,
                () -> admin.list(null, AdminMaintenanceQuoteStatus.WAITING, null, null, null, null, null, 1, 100),
                () -> adminMaintenanceQuoteRecorder.recordResponse(71L, quoteId, response(100L, NOW)));
        com.landy.admin.application.dto.AdminMaintenanceSummary selected = before.requests().stream()
                .filter(r -> r.requestId().equals(id))
                .findFirst()
                .orElseThrow();
        assertThat(selected.counts().waitingCount()).isEqualTo(1);
        assertThat(selected.counts().receivedCount()).isZero();
        assertThat(admin.detail(id).counts().receivedCount()).isEqualTo(1);
    }

    @Test
    void adminPageContentAndTotalCountUseTheSameSnapshot() throws Exception {
        // Isolate this page from other test data with a unique submitted-time interval.
        LocalDateTime from = NOW.minusDays(10);
        maintenanceRequestService.submit(owner, id);
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> org.springframework.test.util.ReflectionTestUtils.setField(
                        requests.findActiveByRequestIdForUpdate(id).orElseThrow(), "submittedAt", from));
        MaintenanceDraftData draft = new MaintenanceDraftData(
                null,
                "서울",
                null,
                null,
                null,
                MaintenanceCategory.CLEANING,
                "이사 전 전체 청소가 필요합니다",
                MaintenanceTiming.ASAP,
                List.of(quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(id)
                        .getFirst()
                        .getVendorId()));
        long second = maintenanceRequestService.create(owner, MaintenanceCommandFixtures.draft(draft));
        maintenanceRequestService.submit(owner, second);
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> org.springframework.test.util.ReflectionTestUtils.setField(
                        requests.findActiveByRequestIdForUpdate(second).orElseThrow(), "submittedAt", from));
        com.landy.admin.application.dto.AdminMaintenanceListResponse before = interleave(
                sql -> sql.startsWith("select count(") && sql.contains("maintenance_requests"),
                () -> admin.list(
                        AdminMaintenanceRequestStatus.SUBMITTED, null, null, null, null, from, from.plusHours(1), 1, 1),
                () -> maintenanceRequestService.close(owner, second));
        assertThat(before.requests()).hasSize(1);
        assertThat(before.totalElements()).isEqualTo(2);
        assertThat(admin.list(
                                AdminMaintenanceRequestStatus.SUBMITTED,
                                null,
                                null,
                                null,
                                null,
                                from,
                                from.plusHours(1),
                                1,
                                1)
                        .totalElements())
                .isEqualTo(1);
    }

    private long startWaiting() {
        maintenanceRequestService.submit(owner, id);
        long quoteId =
                maintenanceRequestService.detail(owner, id).quotes().getFirst().quoteId();
        adminMaintenanceQuoteRecorder.recordDelivery(70L, quoteId, NOW, MaintenanceDeliveryChannel.PHONE);
        return quoteId;
    }

    private boolean isQuoteBatch(String sql) {
        return sql.contains(" from maintenance_quotes ") && !sql.contains("maintenance_requests");
    }

    private <T> T interleave(Predicate<String> pauseBefore, Callable<T> read, Runnable committedWrite)
            throws Exception {
        queryGate.configure(pauseBefore);
        try (java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor()) {
            java.util.concurrent.Future<T> future = executor.submit(() -> {
                queryGate.reader = Thread.currentThread();
                return read.call();
            });
            try {
                assertThat(queryGate.reached.await(10, TimeUnit.SECONDS))
                        .as("reader reached the second query")
                        .isTrue();
                committedWrite.run();
            } finally {
                queryGate.proceed.countDown();
            }
            return future.get(10, TimeUnit.SECONDS);
        } finally {
            queryGate.reader = null;
        }
    }

    static class QueryGate implements StatementInspector {

        volatile Thread reader;
        Predicate<String> pauseBefore;
        CountDownLatch reached;
        CountDownLatch proceed;

        void configure(Predicate<String> predicate) {
            pauseBefore = predicate;
            reached = new CountDownLatch(1);
            proceed = new CountDownLatch(1);
        }

        @Override
        public String inspect(String sql) {
            if (Thread.currentThread() == reader && pauseBefore.test(sql) && reached.getCount() > 0) {
                reached.countDown();
                try {
                    if (!proceed.await(15, TimeUnit.SECONDS))
                        throw new IllegalStateException("snapshot gate timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return sql;
        }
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
                null,
                null,
                "메모");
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
        AdminMaintenanceOperationTargetLoader.class,
        MaintenancePhotoManager.class,
        MaintenanceRequestService.class,
        MaintenanceRequestManager.class,
        AdminMaintenanceQuoteRecorder.class,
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
        QueryGate queryGate() {
            return new QueryGate();
        }

        @Bean
        HibernatePropertiesCustomizer queryInspector(QueryGate gate) {
            return properties -> properties.put("hibernate.session_factory.statement_inspector", gate);
        }
    }
}
