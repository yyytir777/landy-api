package com.landy.batch.maintenance.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.batch.maintenance.application.MaintenancePhotoPurger;
import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupRepository;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupTarget;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;

/** 삭제 대기·방치 업로드 사진의 정리 판정, 트랜잭션 밖 저장소 삭제, 실패 재시도를 검증한다. */
class MaintenancePhotoCleanerTest {

    final LocalDateTime now = LocalDateTime.of(2026, 9, 17, 9, 0);
    final MaintenancePhotoRepository parents = mock(MaintenancePhotoRepository.class);
    final MaintenancePhotoCleanupRepository photos = mock(MaintenancePhotoCleanupRepository.class);
    // core 사진 매핑의 삭제 대기 전이를 같은 행으로 보고, refresh가 그 결과를 배치 매핑에 다시 읽어 온다.
    final EntityManager entityManager = mock(EntityManager.class);
    final Map<Long, MaintenanceRequestPhoto> publicPhotos = new HashMap<>();
    final List<MaintenancePhotoCleanupTarget> rows = new ArrayList<>();
    final FakePurger purger = new FakePurger();
    MaintenancePhotoCleaner cleaner;

    @BeforeEach
    void setup() {
        when(parents.lockParent(2L)).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return Optional.of(mock(MaintenanceRequest.class));
        });
        when(photos.findRequestIdForPhotoId(anyLong())).thenReturn(Optional.of(2L));
        when(photos.findById(anyLong()))
                .thenAnswer(i -> rows.stream()
                        .filter(p -> p.getPhotoId().equals(i.getArgument(0)))
                        .findFirst());
        when(parents.findById(anyLong()))
                .thenAnswer(i -> rows.stream()
                        .filter(p -> p.getPhotoId().equals(i.getArgument(0)))
                        .findFirst()
                        .map(this::publicPhoto));
        doAnswer(i -> {
                    MaintenancePhotoCleanupTarget target = i.getArgument(0);
                    MaintenanceRequestPhoto stored = publicPhotos.get(target.getPhotoId());
                    ReflectionTestUtils.setField(target, "status", stored.getStatus());
                    ReflectionTestUtils.setField(target, "deletedAt", stored.getDeletedAt());
                    return null;
                })
                .when(entityManager)
                .refresh(any());
        when(photos.findCleanupCandidates(any(), anyLong(), any()))
                .thenAnswer(i -> rows.stream()
                        .map(MaintenancePhotoCleanupTarget::getPhotoId)
                        .toList());
        cleaner = new MaintenancePhotoCleaner(
                new MaintenancePhotoCleanupReader(photos),
                transactional(new MaintenancePhotoCleanupWriter(parents, photos, entityManager)),
                purger);
    }

    @Test
    void staleAbandonedUploadIsReconciledAndPurgedOutsideTransactions() {
        var photo = row(1L, MaintenancePhotoStatus.UPLOADING, now.minusHours(26), now.minusHours(25));
        MaintenanceSweepResult result = cleaner.cleanupBatch(now, 0L, 50);
        assertThat(result).isEqualTo(MaintenanceSweepResult.of(1L, 1, 1, 0, false));
        assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
        assertThat(photo.getDeletedAt()).isEqualTo(now);
        assertThat(photo.getLastCleanupAttemptAt()).isEqualTo(now);
        assertThat(purger.purgedKeys).containsExactly("key-1");
    }

    @Test
    void failedStoragePurgeKeepsPendingStateAndRetriesOnTheNextRun() {
        var photo = row(1L, MaintenancePhotoStatus.PURGE_PENDING, now.minusHours(26), now.minusHours(25));
        ReflectionTestUtils.setField(photo, "deletedAt", now.minusHours(1));
        purger.fail = true;
        assertThat(cleaner.cleanupBatch(now, 0L, 50).failed()).isEqualTo(1);
        assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(photo.getDeletedAt()).isEqualTo(now.minusHours(1));
        purger.fail = false;
        assertThat(cleaner.cleanupBatch(now, 0L, 50).succeeded()).isEqualTo(1);
        assertThat(photo.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
        assertThat(purger.purgedKeys).containsExactly("key-1");
    }

    @Test
    void readyAndAlreadyPurgedPhotosAreNeverPurged() {
        var ready = row(1L, MaintenancePhotoStatus.READY, now.minusDays(2), null);
        var purged = row(2L, MaintenancePhotoStatus.PURGED, now.minusDays(2), null);
        cleaner.cleanupBatch(now, 0L, 50);
        assertThat(purger.purgedKeys).isEmpty();
        assertThat(ready.getStatus()).isEqualTo(MaintenancePhotoStatus.READY);
        assertThat(purged.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
    }

    private MaintenancePhotoCleanupTarget row(
            Long photoId, MaintenancePhotoStatus status, LocalDateTime createdAt, LocalDateTime uploadExpiresAt) {
        MaintenancePhotoCleanupTarget photo = BeanUtils.instantiateClass(MaintenancePhotoCleanupTarget.class);
        ReflectionTestUtils.setField(photo, "photoId", photoId);
        ReflectionTestUtils.setField(photo, "requestId", 2L);
        ReflectionTestUtils.setField(photo, "storageKey", "key-" + photoId);
        ReflectionTestUtils.setField(photo, "status", status);
        ReflectionTestUtils.setField(photo, "createdAt", createdAt);
        ReflectionTestUtils.setField(photo, "uploadExpiresAt", uploadExpiresAt);
        rows.add(photo);
        return photo;
    }

    private MaintenanceRequestPhoto publicPhoto(MaintenancePhotoCleanupTarget target) {
        MaintenanceRequestPhoto photo = MaintenanceRequestPhoto.start(2L, 1L, target.getStorageKey(), "image/png", 9);
        ReflectionTestUtils.setField(photo, "status", target.getStatus());
        ReflectionTestUtils.setField(photo, "deletedAt", target.getDeletedAt());
        publicPhotos.put(target.getPhotoId(), photo);
        return photo;
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T target) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(new MemoryTransactionManager(), new AnnotationTransactionAttributeSource()));
        return (T) proxyFactory.getProxy();
    }

    static class FakePurger implements MaintenancePhotoPurger {

        final List<String> purgedKeys = new ArrayList<>();
        boolean fail;

        @Override
        public void purge(String key) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (fail) throw new IllegalStateException("storage unavailable");
            purgedKeys.add(key);
        }
    }

    static class MemoryTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object tx, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}
    }
}
