package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupRepository;

/** 한 번의 사진 정리 실행이 처리할 사진 ID만 읽는다. 항목별 쓰기 트랜잭션은 정리 기록 단계가 연다. */
@Component
@RequiredArgsConstructor
public class MaintenancePhotoCleanupReader {

    private final MaintenancePhotoCleanupRepository maintenancePhotoCleanupRepository;

    /**
     * 고정된 실행 시각의 24시간 전을 안전 기한으로 삼아 이전 ID 다음부터 정리 후보를 제한된 수만 조회한다.
     */
    @Transactional(readOnly = true)
    public List<Long> findCandidates(LocalDateTime now, long afterId, int limit) {
        LocalDateTime cleanupCutoff = now.minusHours(24);
        PageRequest cleanupPage = PageRequest.of(0, limit);
        return maintenancePhotoCleanupRepository.findCleanupCandidates(cleanupCutoff, afterId, cleanupPage);
    }
}
