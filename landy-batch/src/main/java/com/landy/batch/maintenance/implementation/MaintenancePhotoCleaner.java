package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.maintenance.application.MaintenancePhotoPurger;
import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupTarget;

/** 삭제·업로드 중단 사진을 한 페이지씩 정리한다. 실패 항목을 건너뛰어 후속 후보도 같은 실행에서 처리한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaintenancePhotoCleaner {

    private final MaintenancePhotoCleanupReader maintenancePhotoCleanupReader;
    private final MaintenancePhotoCleanupWriter maintenancePhotoCleanupWriter;
    private final MaintenancePhotoPurger maintenancePhotoPurger;

    /**
     * 고정된 기준 시각의 정리 후보를 ID 순으로 처리하고 실패도 지난 커서를 반환한다. 준비 커밋, 트랜잭션 밖 저장소 삭제, 완료 커밋의 경계를 유지한다.
     */
    public MaintenanceSweepResult cleanupBatch(LocalDateTime now, long afterId, int limit) {
        if (limit < 1 || limit == Integer.MAX_VALUE)
            throw new IllegalArgumentException("Maintenance cleanup limit must allow one lookahead item");
        List<Long> cleanupPhotoIds = maintenancePhotoCleanupReader.findCandidates(now, afterId, limit + 1);
        int attempted = Math.min(cleanupPhotoIds.size(), limit);
        long lastId = afterId;
        int failed = 0;
        for (int index = 0; index < attempted; index++) {
            Long photoId = cleanupPhotoIds.get(index);
            lastId = photoId;
            try {
                MaintenancePhotoCleanupTarget photo = maintenancePhotoCleanupWriter.prepare(photoId, now);
                if (photo == null) continue;
                maintenancePhotoPurger.purge(photo.getStorageKey());
                maintenancePhotoCleanupWriter.finish(photo);
            } catch (RuntimeException exception) {
                log.warn("Maintenance photo cleanup will retry photo {}", photoId, exception);
                failed++;
            }
        }
        return MaintenanceSweepResult.of(lastId, attempted, attempted - failed, failed, cleanupPhotoIds.size() > limit);
    }
}
