package com.landy.batch.maintenance.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.maintenance.application.MaintenancePhotoPurger;
import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupRepository;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupTarget;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.application.MaintenancePhotoService;
import com.landy.core.maintenance.application.MaintenancePhotoStorage;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenanceImageValidator;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenancePhotoUploadProcessor;
import com.landy.core.maintenance.implementation.MaintenancePhotoViewLinkIssuer;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/**
 * 사용자 경로가 남긴 삭제 대기·방치 업로드 사진을 정리 배치 매핑이 실제 PostgreSQL에서 정리하는지 검증한다. 업로드 URL이
 * 아직 유효할 수 있는 동안은 지우지 않고, 실패한 항목을 건너뛰어 뒤 후보도 같은 실행에서 처리한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = MaintenancePhotoCleanupPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class MaintenancePhotoCleanupPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    MaintenancePhotoRepository photos;

    @Autowired
    MaintenancePhotoCleanupRepository cleanupTargets;

    @Autowired
    MaintenanceRequestRepository requests;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MaintenancePhotoManager metadata;

    @Autowired
    MaintenancePhotoCleanupReader maintenancePhotoCleanupReader;

    @Autowired
    MaintenancePhotoCleanupWriter maintenancePhotoCleanupWriter;

    @Autowired
    Clock clock;

    @BeforeEach
    void clearRows() {
        photos.deleteAll();
        requests.deleteAll();
    }

    @Test
    void verificationRevokedUploadIsPurgedOnlyAfterTheUploadGrace() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        Long requestId = draft(77L);
        TestStorage storage = new TestStorage();
        MaintenancePhotoService service = service(storage);
        MaintenancePhotoUploadResponse descriptor =
                service.issueUpload(77L, requestId, new MaintenancePhotoUploadCommand("image/png", 9L));
        // 업로드 확인 전에 임대인이 초안을 삭제해 사진도 삭제 대기가 된 상태다.
        tx.executeWithoutResult(s -> {
            requests.findActiveByRequestIdForUpdate(requestId).orElseThrow().markDeleted(LocalDateTime.now(clock));
            metadata.markForDeletion(requestId, LocalDateTime.now(clock));
        });
        TestPurger purger = new TestPurger();
        MaintenancePhotoCleaner cleaner = cleaner(purger);
        cleaner.cleanupBatch(LocalDateTime.now(clock), 0L, 50);
        assertThat(status(descriptor.photoId())).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(purger.purgedKeys).isEmpty();
        jdbc.update(
                "update maintenance_request_photos set created_at=?, upload_expires_at=? where request_id=?",
                LocalDateTime.now(clock).minusHours(26),
                LocalDateTime.now(clock).minusHours(25),
                requestId);
        cleaner.cleanupBatch(LocalDateTime.now(clock), 0L, 50);
        assertThat(status(descriptor.photoId())).isEqualTo(MaintenancePhotoStatus.PURGED);
        assertThat(purger.purgedKeys).hasSize(1);
    }

    @Test
    void failingFirstFiftyCleanupItemsDoNotStarveLaterDeletedPhoto() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        LocalDateTime cutoff = LocalDateTime.now(clock).withNano(0);
        LocalDateTime deletedAt = cutoff.minusDays(1);
        Long requestId = draft(88L);
        tx.executeWithoutResult(status -> {
            for (int index = 0; index < 51; index++) {
                MaintenanceRequestPhoto photo = MaintenanceRequestPhoto.start(
                        requestId,
                        88L,
                        (index < 50 ? "failure-" : "healthy-") + requestId + "-" + index,
                        "image/png",
                        9);
                photo.ready("v1", deletedAt.minusHours(1));
                photo.requestPurge(deletedAt);
                photos.save(photo);
            }
        });
        jdbc.update(
                "update maintenance_request_photos set created_at=? where request_id=?",
                deletedAt.minusHours(2),
                requestId);
        AtomicBoolean storageUnavailable = new AtomicBoolean(true);
        Map<String, Integer> attempts = new HashMap<>();
        MaintenancePhotoPurger purger = key -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            MaintenancePhotoCleanupTarget preparedPhoto = targets(requestId).stream()
                    .filter(photo -> photo.getStorageKey().equals(key))
                    .findFirst()
                    .orElseThrow();
            assertThat(preparedPhoto.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
            assertThat(preparedPhoto.getLastCleanupAttemptAt()).isEqualTo(cutoff);
            attempts.merge(key, 1, Integer::sum);
            if (key.startsWith("failure-") && storageUnavailable.get()) throw new IllegalStateException("offline");
        };
        MaintenancePhotoCleaner cleaner = cleaner(purger);

        MaintenanceSweepResult first = cleaner.cleanupBatch(cutoff, 0L, 50);
        assertThat(first.attempted()).isEqualTo(50);
        assertThat(first.failed()).isEqualTo(50);
        assertThat(first.hasMore()).isTrue();
        assertThat(photos.findByRequestIdOrderByPhotoIdAsc(requestId).getLast().getStatus())
                .isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        MaintenanceSweepResult last = cleaner.cleanupBatch(cutoff, first.lastId(), 50);

        assertThat(last.attempted()).isEqualTo(1);
        assertThat(last.succeeded()).isEqualTo(1);
        assertThat(last.hasMore()).isFalse();
        assertThat(attempts).hasSize(51);
        assertThat(attempts.values()).allSatisfy(count -> assertThat(count).isEqualTo(1));
        List<MaintenanceRequestPhoto> rows = photos.findByRequestIdOrderByPhotoIdAsc(requestId);
        assertThat(rows.getLast().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
        assertThat(rows.subList(0, 50)).allSatisfy(photo -> {
            assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
            assertThat(photo.getDeletedAt()).isEqualTo(deletedAt);
        });

        storageUnavailable.set(false);
        MaintenanceSweepResult retry = cleaner.cleanupBatch(cutoff, 0L, 50);
        assertThat(retry.succeeded()).isEqualTo(50);
        assertThat(retry.failed()).isZero();
        assertThat(retry.hasMore()).isFalse();
        assertThat(photos.findByRequestIdOrderByPhotoIdAsc(requestId))
                .allSatisfy(photo -> assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED));
        assertThat(cleaner.cleanupBatch(cutoff, 0L, 50).attempted()).isZero();
        assertThat(attempts.get(rows.getLast().getStorageKey())).isEqualTo(1);
    }

    @Test
    void completedDeletedPhotoWaitsForBothCreationAndIssuedExpiryGraceInActualQuery() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        Long requestId = draft(90L);
        TestStorage storage = new TestStorage();
        MaintenancePhotoService service = service(storage);
        TestPurger purger = new TestPurger();
        MaintenancePhotoCleaner cleaner = cleaner(purger);
        MaintenancePhotoUploadResponse descriptor =
                service.issueUpload(90L, requestId, new MaintenancePhotoUploadCommand("image/png", 9L));
        service.complete(90L, requestId, descriptor.photoId());
        tx.executeWithoutResult(s -> service.delete(90L, requestId, descriptor.photoId()));
        cleaner.cleanupBatch(LocalDateTime.now(clock), 0L, 50);
        assertThat(purger.purgedKeys).isEmpty();
        jdbc.update(
                "update maintenance_request_photos set created_at=? where photo_id=?",
                LocalDateTime.now(clock).minusHours(26),
                descriptor.photoId());
        cleaner.cleanupBatch(LocalDateTime.now(clock), 0L, 50);
        assertThat(purger.purgedKeys).isEmpty();
        jdbc.update(
                "update maintenance_request_photos set upload_expires_at=? where photo_id=?",
                LocalDateTime.now(clock).minusHours(25),
                descriptor.photoId());
        cleaner.cleanupBatch(LocalDateTime.now(clock), 0L, 50);
        assertThat(purger.purgedKeys).hasSize(1);
        assertThat(status(descriptor.photoId())).isEqualTo(MaintenancePhotoStatus.PURGED);
    }

    private Long draft(Long userId) {
        return new TransactionTemplate(manager)
                .execute(s -> requests.save(MaintenanceRequest.createDraft(
                                userId,
                                new MaintenanceDraftData(null, null, null, null, null, null, null, null, List.of())))
                        .getRequestId());
    }

    private MaintenancePhotoService service(TestStorage storage) {
        return new MaintenancePhotoService(
                metadata,
                new MaintenancePhotoUploadProcessor(metadata, storage, new MaintenanceImageValidator()),
                new MaintenancePhotoViewLinkIssuer(metadata, storage));
    }

    private MaintenancePhotoCleaner cleaner(MaintenancePhotoPurger purger) {
        return new MaintenancePhotoCleaner(maintenancePhotoCleanupReader, maintenancePhotoCleanupWriter, purger);
    }

    private MaintenancePhotoStatus status(Long photoId) {
        return photos.findById(photoId).orElseThrow().getStatus();
    }

    private List<MaintenancePhotoCleanupTarget> targets(Long requestId) {
        return photos.findByRequestIdOrderByPhotoIdAsc(requestId).stream()
                .map(photo -> cleanupTargets.findById(photo.getPhotoId()).orElseThrow())
                .toList();
    }

    static class TestPurger implements MaintenancePhotoPurger {

        final List<String> purgedKeys = new ArrayList<>();

        @Override
        public void purge(String key) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            purgedKeys.add(key);
        }
    }

    static class TestStorage implements MaintenancePhotoStorage {

        @Override
        public UploadDescriptor issueUpload(String key, String type, long size) {
            return new UploadDescriptor(
                    "https://private.example/upload",
                    Map.of("if-none-match", "*"),
                    java.time.Instant.now().plusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        }

        @Override
        public VerifiedPhoto verify(String key, String type, long size) {
            return new VerifiedPhoto("v1");
        }

        @Override
        public MaintenancePhotoViewResponse view(String key, String version) {
            throw new AssertionError();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = {MaintenanceRequest.class, MaintenancePhotoCleanupTarget.class})
    @EnableJpaRepositories(
            basePackageClasses = {MaintenanceRequestRepository.class, MaintenancePhotoCleanupRepository.class})
    @Import({MaintenancePhotoManager.class, MaintenancePhotoCleanupReader.class, MaintenancePhotoCleanupWriter.class})
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
