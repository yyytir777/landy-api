package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;

/**
 * 만료 후보 한 건을 독립 트랜잭션으로 마감한다. 사용자 마감·제출 재시도와 같은 요청 행 잠금과 기한 종료 전이를 쓰므로 운영
 * 기록·탈퇴 정리와도 직렬화된다.
 */
@Component
@RequiredArgsConstructor
@Transactional
public class MaintenanceRequestExpiryWriter {

    private final MaintenanceRequestRepository maintenanceRequestRepository;
    private final MaintenanceRequestManager maintenanceRequestManager;

    /**
     * 만료 후보를 잠근 뒤 현재 상태를 다시 확인해 기한이 지난 요청만 마감한다. 이미 없어진 요청은 건너뛴다.
     */
    public void expire(Long requestId, LocalDateTime now) {
        Optional<MaintenanceRequest> expiryCandidate =
                maintenanceRequestRepository.findActiveByRequestIdForUpdate(requestId);
        expiryCandidate.ifPresent(request -> maintenanceRequestManager.expireIfOverdue(request, now));
    }
}
