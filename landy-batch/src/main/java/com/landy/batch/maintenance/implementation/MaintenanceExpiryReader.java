package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.maintenance.infra.batch.persistence.MaintenanceExpiryCandidateRepository;

/** 한 번의 만료 실행이 처리할 요청 ID만 읽는다. 항목별 쓰기 트랜잭션은 호출 단계가 연다. */
@Component
@RequiredArgsConstructor
public class MaintenanceExpiryReader {

    private final MaintenanceExpiryCandidateRepository maintenanceExpiryCandidateRepository;

    /**
     * 고정된 기준 시각의 만료 후보를 이전 ID 다음부터 읽는다. 실패 여부와 무관한 ID 순서로 후속 요청의 정체를 막는다.
     */
    public List<Long> findExpired(LocalDateTime now, long afterId, int limit) {
        PageRequest expiryPage = PageRequest.of(0, limit);
        return maintenanceExpiryCandidateRepository.findExpiredRequestIds(now, afterId, expiryPage);
    }
}
