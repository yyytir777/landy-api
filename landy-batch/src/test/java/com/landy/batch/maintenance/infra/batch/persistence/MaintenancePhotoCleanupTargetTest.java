package com.landy.batch.maintenance.infra.batch.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;

/**
 * 정리 대상 판정과 정리 시도·완료 전이를 검증한다. 오래된 업로드를 삭제 대기로 돌리는 전이는 사용자 경로의 core
 * {@code MaintenanceRequestPhoto#requestPurge}와 같은 상태를 남겨야 하므로 두 매핑을 대조한다.
 */
class MaintenancePhotoCleanupTargetTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 12, 0);

    @Test
    void attemptAndCompletionAreOnlyRecordedForPendingPurge() {
        var pending = target(MaintenancePhotoStatus.PURGE_PENDING, NOW.minusDays(2), null);
        pending.recordCleanupAttempt(NOW);
        assertThat(pending.getLastCleanupAttemptAt()).isEqualTo(NOW);
        pending.purged();
        assertThat(pending.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
        assertThatThrownBy(() -> pending.recordCleanupAttempt(NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(pending::purged).isInstanceOf(IllegalStateException.class);
        var ready = target(MaintenancePhotoStatus.READY, NOW.minusDays(2), null);
        assertThatThrownBy(() -> ready.recordCleanupAttempt(NOW)).isInstanceOf(IllegalStateException.class);
    }

    private MaintenancePhotoCleanupTarget target(
            MaintenancePhotoStatus status, LocalDateTime createdAt, LocalDateTime uploadExpiresAt) {
        MaintenancePhotoCleanupTarget target = BeanUtils.instantiateClass(MaintenancePhotoCleanupTarget.class);
        ReflectionTestUtils.setField(target, "photoId", 1L);
        ReflectionTestUtils.setField(target, "requestId", 2L);
        ReflectionTestUtils.setField(target, "storageKey", "key");
        ReflectionTestUtils.setField(target, "status", status);
        ReflectionTestUtils.setField(target, "createdAt", createdAt);
        ReflectionTestUtils.setField(target, "uploadExpiresAt", uploadExpiresAt);
        return target;
    }
}
