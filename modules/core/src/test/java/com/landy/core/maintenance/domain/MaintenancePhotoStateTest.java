package com.landy.core.maintenance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;

/** 사용자 경로의 사진 삭제 의도 전이를 검증한다. 정리 시도·완료 기록은 landy-batch의 정리 매핑이 검증한다. */
class MaintenancePhotoStateTest {

    @Test
    void repeatedDeletionPreservesOriginalTime() {
        var now = LocalDateTime.of(2026, 9, 17, 12, 0);
        var p = MaintenanceRequestPhoto.start(1L, 2L, "key", "image/png", 9);
        p.ready("v1", now.minusHours(1));
        p.requestPurge(now);
        p.requestPurge(now.plusHours(1));
        assertThat(p.getDeletedAt()).isEqualTo(now);
        assertThat(p.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
        assertThat(p.getUploadSettledAt()).isEqualTo(now.minusHours(1));
    }

    @Test
    void alreadyPurgedPhotoIsUnchangedByCascadeDeletion() {
        var now = LocalDateTime.of(2026, 9, 17, 12, 0);
        var p = MaintenanceRequestPhoto.start(1L, 2L, "key", "image/png", 9);
        p.ready("v1", now.minusHours(1));
        p.requestPurge(now);
        // 저장소 정리 완료는 배치 매핑이 같은 행에 기록한다.
        ReflectionTestUtils.setField(p, "status", MaintenancePhotoStatus.PURGED);
        p.requestPurge(now.plusDays(1));
        assertThat(p.getDeletedAt()).isEqualTo(now);
        assertThat(p.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGED);
    }

    @Test
    void lateUploadRejectionPreservesOriginalDeletionTime() {
        var now = LocalDateTime.of(2026, 9, 17, 12, 0);
        var p = MaintenanceRequestPhoto.start(1L, 2L, "key", "image/png", 9);
        p.requestPurge(now);
        p.uploadRejected(now.plusMinutes(1));
        assertThat(p.getDeletedAt()).isEqualTo(now);
        assertThat(p.getStatus()).isEqualTo(MaintenancePhotoStatus.PURGE_PENDING);
    }
}
