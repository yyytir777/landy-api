package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.implementation.MaintenanceImageValidator;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenancePhotoUploadProcessor;
import com.landy.core.maintenance.implementation.MaintenancePhotoViewLinkIssuer;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 사진 업로드·완료·삭제·조회의 사용자 경로를 검증한다. 삭제 대기 사진의 저장소 정리는 landy-batch가 검증한다. */
class MaintenancePhotoServiceTest {

    final Clock clock = Clock.fixed(Instant.parse("2026-09-17T00:00:00Z"), ZoneId.of("Asia/Seoul"));
    final MaintenancePhotoRepository repo = mock(MaintenancePhotoRepository.class);
    final MaintenanceRequest parent = mock(MaintenanceRequest.class);
    final List<MaintenanceRequestPhoto> rows = new ArrayList<>();
    final FakeStorage storage = new FakeStorage();
    MaintenancePhotoService service;
    MaintenancePhotoManager metadata;

    @BeforeEach
    void setup() {
        when(parent.getUserId()).thenReturn(1L);
        when(parent.getStatus()).thenReturn(MaintenanceRequestStatus.DRAFT);
        when(repo.lockParent(2L)).thenReturn(Optional.of(parent));
        when(repo.findParent(2L)).thenReturn(Optional.of(parent));
        when(repo.save(any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            MaintenanceRequestPhoto p = i.getArgument(0);
            ReflectionTestUtils.setField(p, "photoId", (long) rows.size() + 1);
            ReflectionTestUtils.setField(p, "createdAt", LocalDateTime.now(clock));
            rows.add(p);
            return p;
        });
        when(repo.findById(anyLong()))
                .thenAnswer(i -> rows.stream()
                        .filter(p -> p.getPhotoId().equals(i.getArgument(0)))
                        .findFirst());
        when(repo.findByRequestIdOrderByPhotoIdAsc(2L)).thenAnswer(i -> List.copyOf(rows));
        ProxyFactory proxy = new ProxyFactory(new MaintenancePhotoManager(repo, clock));
        proxy.addAdvice(
                new TransactionInterceptor(new MemoryTransactionManager(), new AnnotationTransactionAttributeSource()));
        metadata = (MaintenancePhotoManager) proxy.getProxy();
        service = new MaintenancePhotoService(
                metadata,
                new MaintenancePhotoUploadProcessor(metadata, storage, new MaintenanceImageValidator()),
                new MaintenancePhotoViewLinkIssuer(metadata, storage));
    }

    @Test
    void issueThenCompleteReservesQuotaAndPinsVersionOutsideTransaction() {
        MaintenancePhotoUploadResponse url = service.issueUpload(1L, 2L, body());
        assertThat(url.photoId()).isEqualTo(1L);
        assertThat(url.method()).isEqualTo("PUT");
        assertThat(url.headers()).containsEntry("if-none-match", "*");
        assertThat(rows.getFirst().getUploadExpiresAt())
                .isEqualTo(LocalDateTime.now(clock).plusMinutes(5));
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.UPLOADING);
        assertThat(metadata.listReady(2L)).isEmpty();
        assertThatThrownBy(() -> metadata.assertReadyForSubmission(2L)).isInstanceOf(BusinessException.class);
        MaintenancePhotoResponse result = service.complete(1L, 2L, url.photoId());
        assertThat(result.contentType()).isEqualTo("image/png");
        assertThat(rows.getFirst().getObjectVersionId()).isEqualTo("version-1");
        assertThat(storage.key).startsWith("maintenance/requests/2/");
        assertThat(metadata.listReady(2L)).containsExactly(result);
        metadata.assertReadyForSubmission(2L);
    }

    @Test
    void completedPhotoReplayAfterSubmissionReturnsOriginalWithoutStorageCall() {
        ready();
        MaintenancePhotoResponse original = service.complete(1L, 2L, 1L);
        when(parent.getStatus()).thenReturn(MaintenanceRequestStatus.SUBMITTED);
        storage.failVerify = true;
        assertThat(service.complete(1L, 2L, 1L)).isEqualTo(original);
        assertThat(storage.verifications).isEqualTo(1);
    }

    @Test
    void rejectsForeignIssueAndCompletionBeforeStorage() {
        assertThatThrownBy(() -> service.issueUpload(9L, 2L, body())).isInstanceOf(BusinessException.class);
        assertThat(storage.key).isNull();
        service.issueUpload(1L, 2L, body());
        assertThatThrownBy(() -> service.complete(9L, 2L, 1L)).isInstanceOf(BusinessException.class);
        assertThat(storage.verifications).isZero();
    }

    @Test
    void invalidIntentCreatesNoReservation() {
        for (MaintenancePhotoUploadCommand input : List.of(
                new MaintenancePhotoUploadCommand("application/pdf", 9L),
                new MaintenancePhotoUploadCommand("image/png", 0L),
                new MaintenancePhotoUploadCommand("image/png", 10485761L),
                new MaintenancePhotoUploadCommand("image/png", null))) {
            assertThatThrownBy(() -> service.issueUpload(1L, 2L, input))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_PHOTO_INVALID));
        }
        assertThat(rows).isEmpty();
    }

    @Test
    void pendingCountsTowardCapAndBlocksSubmit() {
        for (int i = 0; i < 10; i++) rows.add(MaintenanceRequestPhoto.start(2L, 1L, "k" + i, "image/png", 9));
        assertThatThrownBy(() -> service.issueUpload(1L, 2L, body())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> metadata.assertReadyForSubmission(2L)).isInstanceOf(BusinessException.class);
        assertThat(storage.key).isNull();
    }

    @Test
    void signingFailureKeepsDurablePurgeIntent() {
        storage.failIssue = true;
        assertThatThrownBy(() -> service.issueUpload(1L, 2L, body())).isInstanceOf(BusinessException.class);
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(rows.getFirst().isDeleted()).isTrue();
    }

    @Test
    void missingObjectAndTransientVerificationFailureRemainRetryable() {
        service.issueUpload(1L, 2L, body());
        storage.missing = true;
        assertThatThrownBy(() -> service.complete(1L, 2L, 1L))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_PHOTO_INVALID));
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.UPLOADING);
        storage.missing = false;
        storage.failVerify = true;
        assertThatThrownBy(() -> service.complete(1L, 2L, 1L))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE));
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.UPLOADING);
        storage.failVerify = false;
        service.complete(1L, 2L, 1L);
    }

    @Test
    void invalidActualMetadataRevokesIntentAndLeavesDurablePurgeIntent() {
        service.issueUpload(1L, 2L, body());
        storage.invalid = true;
        assertThatThrownBy(() -> service.complete(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(rows.getFirst().getDeletedAt()).isEqualTo(LocalDateTime.now(clock));
        assertThat(rows.getFirst().getUploadSettledAt()).isEqualTo(LocalDateTime.now(clock));
    }

    @Test
    void deletionDuringVerificationNeverBecomesReady() {
        service.issueUpload(1L, 2L, body());
        storage.duringVerify = () -> when(parent.isDeleted()).thenReturn(true);
        assertThatThrownBy(() -> service.complete(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
    }

    @Test
    void deletionDuringSigningNeverExposesCapability() {
        storage.duringIssue = () -> when(parent.isDeleted()).thenReturn(true);
        assertThatThrownBy(() -> service.issueUpload(1L, 2L, body())).isInstanceOf(BusinessException.class);
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(rows.getFirst().getUploadExpiresAt()).isNull();
    }

    @Test
    void deleteRevokesNewUrlsAndLeavesDurablePurgeIntent() {
        ready();
        service.delete(1L, 2L, 1L);
        assertThatThrownBy(() -> service.viewUrl(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
        assertThat(rows.getFirst().getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(rows.getFirst().getDeletedAt()).isEqualTo(LocalDateTime.now(clock));
        assertThat(metadata.listReady(2L)).isEmpty();
    }

    @Test
    void ownerCanViewAndForeignCannot() {
        ready();
        assertThat(service.viewUrl(1L, 2L, 1L).url()).isEqualTo("https://private.example/view");
        assertThatThrownBy(() -> service.viewUrl(9L, 2L, 1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void deletedParentAndForeignDeleteAreRejected() {
        ready();
        assertThatThrownBy(() -> service.delete(9L, 2L, 1L)).isInstanceOf(BusinessException.class);
        when(parent.getStatus()).thenReturn(MaintenanceRequestStatus.SUBMITTED);
        assertThatThrownBy(() -> service.delete(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
        when(parent.isDeleted()).thenReturn(true);
        assertThatThrownBy(() -> service.complete(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.viewUrl(1L, 2L, 1L)).isInstanceOf(BusinessException.class);
    }

    private void ready() {
        service.issueUpload(1L, 2L, body());
        service.complete(1L, 2L, 1L);
    }

    private MaintenancePhotoUploadCommand body() {
        return new MaintenancePhotoUploadCommand("image/png", 9L);
    }

    static class FakeStorage implements MaintenancePhotoStorage {

        String key;
        boolean failIssue, failVerify, missing, invalid;
        int verifications;
        Runnable duringIssue = () -> {};
        Runnable duringVerify = () -> {};

        public UploadDescriptor issueUpload(String key, String type, long size) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            this.key = key;
            duringIssue.run();
            if (failIssue) throw new IllegalStateException();
            return new UploadDescriptor(
                    "https://private.example/upload",
                    Map.of("if-none-match", "*"),
                    Instant.parse("2026-09-17T00:05:00Z"));
        }

        public VerifiedPhoto verify(String key, String type, long size) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            verifications++;
            duringVerify.run();
            if (missing) throw new MissingPhotoException();
            if (invalid) throw new InvalidPhotoException();
            if (failVerify) throw new IllegalStateException();
            return new VerifiedPhoto("version-1");
        }

        public MaintenancePhotoViewResponse view(String key, String version) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(version).isEqualTo("version-1");
            return new MaintenancePhotoViewResponse(
                    "https://private.example/view", Instant.parse("2026-09-17T00:05:00Z"));
        }
    }

    static class MemoryTransactionManager extends AbstractPlatformTransactionManager {

        protected Object doGetTransaction() {
            return new Object();
        }

        protected void doBegin(Object tx, TransactionDefinition definition) {}

        protected void doCommit(DefaultTransactionStatus status) {}

        protected void doRollback(DefaultTransactionStatus status) {}
    }
}
