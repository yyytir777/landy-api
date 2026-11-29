package com.landy.batch.notification.application.send;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.DispatchSummary;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;

/**
 * 대기 outbox를 소진될 때까지 반복 발송하고 결과를 누적한다. 외부 호출을 감싸는 트랜잭션은 열지 않는다.
 *
 * <p>일일 알림 Job의 발송 Step만 쓰는 drain이라 batch가 소유한다. 한 묶음의 선점·발송·기록은 core 공용
 * {@link NotificationOutboxDispatcher}가 그대로 담당한다.
 */
@Service
@RequiredArgsConstructor
public class NotificationDispatchService {

    private final NotificationOutboxDispatcher notificationOutboxDispatcher;

    /** 한 번에 정해진 수만큼 선점하며 대기 대상이 소진될 때까지 결과를 누적한다. */
    public DispatchSummary dispatchReadyUntilDrained(int batchSize) {
        int totalProcessedCount = 0;
        DispatchResult totalResult = DispatchResult.empty();
        DispatchSummary batchSummary;
        do {
            batchSummary = notificationOutboxDispatcher.dispatchBatch(batchSize);
            totalProcessedCount += batchSummary.processedCount();
            totalResult = totalResult.plus(batchSummary.result());
        } while (batchSummary.processedCount() == batchSize);
        return DispatchSummary.of(totalProcessedCount, totalResult);
    }
}
