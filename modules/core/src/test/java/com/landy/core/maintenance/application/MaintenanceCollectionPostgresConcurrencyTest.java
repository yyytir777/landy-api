package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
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

import com.landy.core.fixture.MaintenanceCommandFixtures;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestReader;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

/**
 * 집수리 요청의 동시 제출·탈퇴 경합과 공개 조회의 단일 스냅샷을 실제 PostgreSQL에서 검증한다.
 * 운영자 회신과 사용자 마감의 경합, 관리자 조회의 스냅샷은 landy-admin이 검증한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = MaintenanceCollectionPostgresConcurrencyTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class MaintenanceCollectionPostgresConcurrencyTest {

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
    MaintenanceRequestRepository requests;

    @Autowired
    MaintenanceVendorRepository vendors;

    @Autowired
    UserRepository users;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    QueryGate queryGate;

    @Autowired
    MaintenancePhotoRepository photos;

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
    void simultaneousSubmissionsCreateOneTargetSet() throws Exception {
        assertThat(race(
                        () -> maintenanceRequestService.submit(owner, id),
                        () -> maintenanceRequestService.submit(owner, id)))
                .allMatch(Objects::isNull);
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail detail =
                maintenanceRequestService.detail(owner, id);
        assertThat(detail.quotes()).hasSize(2);
        assertThat(detail.request().vendorIds()).isEmpty();
        assertThat(detail.quotes().stream().map(q -> q.vendorId()).distinct()).hasSize(2);
    }

    @Test
    void draftCreationWaitsForWithdrawalAndCannotInsertAfterItsDeletionFence() throws Exception {
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        try (java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final java.util.concurrent.Future<?>[] pending = new java.util.concurrent.Future<?>[1];
            new TransactionTemplate(manager).executeWithoutResult(status -> {
                User locked = users.findActiveByUserIdForUpdate(owner).orElseThrow();
                pending[0] = executor.submit(() -> {
                    started.countDown();
                    maintenanceRequestService.create(
                            owner,
                            MaintenanceCommandFixtures.draft(
                                    new MaintenanceDraftData(null, null, null, null, null, null, null, null, null)));
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> pending[0].get(200, TimeUnit.MILLISECONDS))
                            .isInstanceOf(java.util.concurrent.TimeoutException.class);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                locked.markDeleted(NOW);
            });
            assertThatThrownBy(() -> pending[0].get(10, TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(BusinessException.class);
            assertThat(requests.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescRequestIdDesc(
                                    owner, org.springframework.data.domain.PageRequest.of(0, 100))
                            .getContent())
                    .hasSize(1);
        }
    }

    @Test
    void publicDetailKeepsParentAndQuotesInOneSnapshotDuringClose() throws Exception {
        startWaiting();
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail before = interleave(
                this::isQuoteBatch,
                () -> maintenanceRequestService.detail(owner, id),
                () -> maintenanceRequestService.close(owner, id));
        assertThat(before.request().status()).isEqualTo(ExternalMaintenanceRequestStatus.COLLECTING);
        assertThat(before.quotes()).anyMatch(q -> q.status() == ExternalMaintenanceQuoteStatus.WAITING);
        assertThat(before.counts().pendingCount()).isEqualTo(2);
        assertThat(maintenanceRequestService.detail(owner, id).request().status())
                .isEqualTo(ExternalMaintenanceRequestStatus.CLOSED);
    }

    @Test
    void publicListDoesNotAttachSubmittedTargetsToPreviouslyReadDraft() throws Exception {
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse before = interleave(
                this::isQuoteBatch,
                () -> maintenanceRequestService.list(owner, 1, 20),
                () -> maintenanceRequestService.submit(owner, id));
        assertThat(before.items()).hasSize(1);
        assertThat(before.items().getFirst().status()).isEqualTo(ExternalMaintenanceRequestStatus.DRAFT);
        assertThat(before.items().getFirst().counts().targetCount()).isZero();
        assertThat(maintenanceRequestService.detail(owner, id).counts().targetCount())
                .isEqualTo(2);
    }

    @Test
    void nestedPhotoMetadataReadJoinsTheParentSnapshot() throws Exception {
        com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail before = interleave(
                sql -> sql.contains(" from maintenance_request_photos "),
                () -> maintenanceRequestService.detail(owner, id),
                () -> new TransactionTemplate(manager).executeWithoutResult(tx -> {
                    requests.findActiveByRequestIdForUpdate(id).orElseThrow();
                    MaintenanceRequestPhoto photo =
                            MaintenanceRequestPhoto.start(id, owner, "snapshot/" + UUID.randomUUID(), "image/png", 8);
                    photo.ready("v1", NOW);
                    photos.save(photo);
                }));
        assertThat(before.photos()).isEmpty();
        assertThat(maintenanceRequestService.detail(owner, id).photos()).hasSize(1);
    }

    /** 운영자의 첫 전달 기록 뒤 저장 상태를 SQL로 만든다. 전달 기록 자체는 landy-admin이 검증한다. */
    private long startWaiting() {
        maintenanceRequestService.submit(owner, id);
        long quoteId =
                maintenanceRequestService.detail(owner, id).quotes().getFirst().quoteId();
        jdbc.update(
                "update maintenance_requests set status='COLLECTING', collection_started_at=?, closes_at=? where request_id=?",
                NOW,
                NOW.plusHours(48),
                id);
        jdbc.update("update maintenance_quotes set status='WAITING', sent_at=? where quote_id=?", NOW, quoteId);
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

    List<Throwable> race(Runnable a, Runnable b) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<Throwable> left = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    a.run();
                    return null;
                } catch (Throwable e) {
                    return e;
                }
            };
            Callable<Throwable> right = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    b.run();
                    return null;
                } catch (Throwable e) {
                    return e;
                }
            };
            java.util.concurrent.Future<Throwable> f = executor.submit(left);
            java.util.concurrent.Future<Throwable> g = executor.submit(right);
            return Arrays.asList(f.get(20, TimeUnit.SECONDS), g.get(20, TimeUnit.SECONDS));
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = {MaintenanceRequest.class, User.class, Property.class})
    @EnableJpaRepositories(
            basePackageClasses = {MaintenanceRequestRepository.class, UserRepository.class, PropertyRepository.class})
    @Import({
        // 사진 메타데이터 조회도 부모 스냅샷에 묶이는지 보려면 실제 사진 조회가 필요하다.
        MaintenancePhotoManager.class,
        MaintenanceRequestService.class,
        MaintenanceRequestManager.class,
        MaintenanceRequestReader.class
    })
    static class App {

        @Bean
        Clock clock() {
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
