package com.landy.core.notification.implementation.send;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.util.Pair;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.notification.application.dto.DispatchClaim;
import com.landy.core.notification.application.dto.DispatchMessage;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.DispatchSummary;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;

/**
 * 발송 대상 한 묶음을 선점하고 외부 FCM 호출 뒤 결과를 기록하는 공용 작업이다.
 *
 * <p>자체 트랜잭션은 열지 않는다. 별도 recorder 빈의 선점 커밋과 결과 기록 커밋 사이에서 FCM을 호출한다.
 * 사용자 이벤트·관리자·배치가 이 작업을 공유하며, 빈 대상은 트랜잭션과 외부 호출 없이 끝낸다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationOutboxDispatcher {

    private static final int FCM_SEND_EACH_BATCH_SIZE = 500;

    private final NotificationOutboxRecorder notificationOutboxRecorder;
    private final PushGateway pushGateway;
    private final Clock clock;

    /** 대기·재시도 대상 outbox를 선점한 뒤 외부 발송과 결과 저장을 분리해 실행한다. 반환된 선점 건수로 호출자가 다음 묶음을 처리할지 판단한다. */
    public DispatchSummary dispatchBatch(int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("notification.schedule.dispatch-size는 양수여야 합니다.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        DispatchClaim claim = notificationOutboxRecorder.claimReady(size, now);
        DispatchResult sendResult = sendEachInBatches(claim.messages(), now);
        DispatchResult result = claim.result().plus(sendResult);
        // 발송 Step은 남은 게 없을 때까지 반복 호출된다. 마지막 호출은 대부분 0건이라 집은 게 있을 때만 남긴다.
        if (claim.claimedCount() > 0) {
            log.info(
                    "[NotificationDispatch] claimed={}, sent={}, failed={}, skipped={}",
                    claim.claimedCount(),
                    result.sent(),
                    result.failed(),
                    result.skipped());
        }
        return DispatchSummary.of(claim.claimedCount(), result);
    }

    /** 방금 만든 알림을 기다리지 않고 바로 보낸다. 결제 감지 푸시와 어드민 커스텀 알림이 쓴다. */
    public DispatchResult dispatchSpecific(List<NotificationOutboxEvent> outboxes) {
        if (outboxes.isEmpty()) {
            return DispatchResult.empty();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> outboxIds = outboxes.stream()
                .map(NotificationOutboxEvent::getNotificationOutboxEventId)
                .toList();
        DispatchClaim claim = notificationOutboxRecorder.claimSpecific(outboxIds, now);
        DispatchResult sendResult = sendEachInBatches(claim.messages(), now);
        return claim.result().plus(sendResult);
    }

    /** FCM의 일괄 요청 크기에 맞춰 메시지를 나누고 각 묶음의 성공·실패·건너뜀 결과를 합산한다. */
    private DispatchResult sendEachInBatches(List<DispatchMessage> messages, LocalDateTime now) {
        DispatchResult total = DispatchResult.empty();
        for (int start = 0; start < messages.size(); start += FCM_SEND_EACH_BATCH_SIZE) {
            int end = Math.min(start + FCM_SEND_EACH_BATCH_SIZE, messages.size());
            DispatchResult batchResult = sendBatch(messages.subList(start, end), now);
            total = total.plus(batchResult);
        }
        return total;
    }

    /** 한 묶음의 푸시를 전송하고 개별 결과를 기록한다. 요청 전체가 실패하면 묶음의 outbox를 실패로 남겨 재시도할 수 있게 한다. */
    private DispatchResult sendBatch(List<DispatchMessage> batch, LocalDateTime now) {
        List<PushSendResult> results;
        try {
            // 외부 I/O: 트랜잭션 밖에서 실행된다
            List<Pair<String, PushContent>> tokenMessages = toTokenMessages(batch);
            results = pushGateway.sendEach(tokenMessages);
        } catch (RuntimeException e) {
            // FCM 호출 자체가 실패해 배치 전체가 실패한다. 개별 실패와 달리 외부 장애 신호다.
            log.warn("[NotificationDispatch] FCM 배치 발송 실패: size={}", batch.size(), e);
            return notificationOutboxRecorder.markAllFailed(batch, now, e.getMessage());
        }
        return notificationOutboxRecorder.markByResults(batch, results, now);
    }

    /** 선점 시 확정한 토큰과 푸시 내용을 외부 전송 포트의 입력 쌍으로 옮겨 순서별 결과 대응을 유지한다. */
    private List<Pair<String, PushContent>> toTokenMessages(List<DispatchMessage> batch) {
        return batch.stream()
                .map(message -> Pair.of(message.tokenValue(), message.content()))
                .toList();
    }
}
