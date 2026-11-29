package com.landy.core.maintenance.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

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
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 사진 업로드·삭제 의도와 요청 삭제의 실제 PostgreSQL 왕복을 검증한다. 삭제 대기 사진의 저장소 정리는 landy-batch가 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = MaintenancePhotoPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class MaintenancePhotoPostgresTest {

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
    MaintenanceRequestRepository requests;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    MaintenancePhotoManager metadata;

    @Autowired
    Clock clock;

    @BeforeEach
    void clearRows() {
        photos.deleteAll();
        requests.deleteAll();
    }

    @Test
    void committedIntentBlocksSubmitAndDeletedRequestCannotResurrectAfterVerification() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(manager);
        Long requestId = tx.execute(s -> requests.save(MaintenanceRequest.createDraft(
                        77L, new MaintenanceDraftData(null, null, null, null, null, null, null, null, List.of())))
                .getRequestId());
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TestStorage storage = new TestStorage() {
            public VerifiedPhoto verify(String key, String type, long size) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                        .isFalse();
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return new VerifiedPhoto("v1");
            }

            public MaintenancePhotoViewResponse view(String key, String version) {
                throw new AssertionError();
            }
        };
        MaintenancePhotoService service = new MaintenancePhotoService(
                metadata,
                new MaintenancePhotoUploadProcessor(metadata, storage, new MaintenanceImageValidator()),
                new MaintenancePhotoViewLinkIssuer(metadata, storage));
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            MaintenancePhotoUploadResponse descriptor =
                    service.issueUpload(77L, requestId, new MaintenancePhotoUploadCommand("image/png", 9L));
            MaintenanceRequestPhoto persisted =
                    photos.findById(descriptor.photoId()).orElseThrow();
            assertThat(persisted.getUploadExpiresAt())
                    .isEqualTo(LocalDateTime.ofInstant(descriptor.expiresAt(), clock.getZone()));
            Future<MaintenancePhotoResponse> upload =
                    executor.submit(() -> service.complete(77L, requestId, descriptor.photoId()));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
                            requests.findActiveByRequestIdForUpdate(requestId).orElseThrow();
                            metadata.assertReadyForSubmission(requestId);
                        }))
                        .isInstanceOf(BusinessException.class);
                tx.executeWithoutResult(s -> {
                    requests.findActiveByRequestIdForUpdate(requestId)
                            .orElseThrow()
                            .markDeleted(LocalDateTime.now(clock));
                    metadata.markForDeletion(requestId, LocalDateTime.now(clock));
                });
            } finally {
                release.countDown();
            }
            assertThatThrownBy(() -> upload.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(BusinessException.class);
        }
        MaintenanceRequestPhoto revoked =
                photos.findByRequestIdOrderByPhotoIdAsc(requestId).getFirst();
        assertThat(revoked.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(revoked.isDeleted()).isTrue();
        assertThat(revoked.getObjectVersionId()).isNull();
    }

    @Test
    void requestDeletionAndPhotoDeletionRollBackTogether() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        Long requestId = tx.execute(status -> requests.save(MaintenanceRequest.createDraft(
                        91L, new MaintenanceDraftData(null, null, null, null, null, null, null, null, List.of())))
                .getRequestId());
        TestStorage storage = new TestStorage();
        MaintenancePhotoService service = new MaintenancePhotoService(
                metadata,
                new MaintenancePhotoUploadProcessor(metadata, storage, new MaintenanceImageValidator()),
                new MaintenancePhotoViewLinkIssuer(metadata, storage));
        MaintenancePhotoUploadResponse descriptor =
                service.issueUpload(91L, requestId, new MaintenancePhotoUploadCommand("image/png", 9L));
        service.complete(91L, requestId, descriptor.photoId());

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    requests.findActiveByRequestIdForUpdate(requestId)
                            .orElseThrow()
                            .markDeleted(LocalDateTime.now(clock));
                    metadata.markForDeletion(requestId, LocalDateTime.now(clock));
                    throw new IllegalStateException("삭제 중 실패");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(requests.findById(requestId).orElseThrow().isDeleted()).isFalse();
        MaintenanceRequestPhoto photo = photos.findById(descriptor.photoId()).orElseThrow();
        assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.READY);
        assertThat(photo.isDeleted()).isFalse();
    }

    static class TestStorage implements MaintenancePhotoStorage {

        public UploadDescriptor issueUpload(String key, String type, long size) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return new UploadDescriptor(
                    "https://private.example/upload",
                    Map.of("if-none-match", "*"),
                    java.time.Instant.now().plusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        }

        public VerifiedPhoto verify(String key, String type, long size) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return new VerifiedPhoto("v1");
        }

        public MaintenancePhotoViewResponse view(String key, String version) {
            throw new AssertionError();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = MaintenanceRequest.class)
    @EnableJpaRepositories(basePackageClasses = MaintenanceRequestRepository.class)
    @Import(MaintenancePhotoManager.class)
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
