package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;

/** 만료 후보 한 페이지를 처리하며 별도 변경 작업 호출로 각 요청을 독립적으로 커밋한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaintenanceExpiryProcessor {

    private final MaintenanceExpiryReader maintenanceExpiryReader;
    private final MaintenanceRequestExpiryWriter maintenanceRequestExpiryWriter;

    /**
     * 기준 시각과 ID 커서로 한 페이지를 처리한다. 실패한 요청도 커서를 지나게 하고 실패 수를 반환해 호출자가 후속 처리와 재시작을 결정한다.
     */
    public MaintenanceSweepResult expireBatch(LocalDateTime now, long afterId, int limit) {
        if (limit < 1 || limit == Integer.MAX_VALUE)
            throw new IllegalArgumentException("Maintenance expiry limit must allow one lookahead item");
        List<Long> expiredRequestIds = maintenanceExpiryReader.findExpired(now, afterId, limit + 1);
        int attempted = Math.min(expiredRequestIds.size(), limit);
        long lastId = afterId;
        int failed = 0;
        for (int index = 0; index < attempted; index++) {
            Long requestId = expiredRequestIds.get(index);
            lastId = requestId;
            try {
                maintenanceRequestExpiryWriter.expire(requestId, now);
            } catch (RuntimeException exception) {
                log.warn("Maintenance expiry will retry request {}", requestId, exception);
                failed++;
            }
        }
        return MaintenanceSweepResult.of(
                lastId, attempted, attempted - failed, failed, expiredRequestIds.size() > limit);
    }
}
