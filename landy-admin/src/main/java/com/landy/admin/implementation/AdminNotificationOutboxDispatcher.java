package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminDispatchClaim;
import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminDispatchSummary;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.fcm.AdminFcmClient;

/**
 * 관리자가 요청한 알림 발송을 선점하고 외부 FCM 호출 뒤 결과를 기록한다.
 *
 * <p>자체 트랜잭션은 열지 않는다. 별도 recorder 빈의 선점 커밋과 결과 기록 커밋 사이에서 FCM을 호출하며, 빈 대상은 트랜잭션과
 * 외부 호출 없이 끝낸다. 같은 대기열을 사용자 경로·배치의 발송기도 소비하므로 묶음 크기와 실패 처리, 로그 태그
 * ({@code [NotificationDispatch]})를 그쪽과 같게 둔다.
 *
 * <p>공개 작업은 관리자 수동 dispatch({@link #dispatchBatch}), 방금 적재한 알림의 즉시 발송({@link #dispatchSpecific})이다.
 * 계약서 결과 알림을 커밋한 뒤 대기열을 바로 보내야 하는 계약서 관리 경로도 {@link #dispatchBatch}를 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminNotificationOutboxDispatcher {

    private static final int FCM_SEND_EACH_BATCH_SIZE = 500;

    private final AdminNotificationOutboxRecorder adminNotificationOutboxRecorder;
    private final AdminFcmClient adminFcmClient;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 대기·재시도 대상 outbox를 최대 {@code size}건 선점한 뒤 외부 발송과 결과 저장을 분리해 실행한다. 관리자 알림만이 아니라
     * 사용자 경로·배치가 적재한 행까지 대기열 전체를 같은 규칙으로 보낸다. 반환한 선점 건수로 호출자가 다음 묶음을 처리할지
     * 판단한다. 호출자 트랜잭션 밖에서 불러야 선점이 FCM 호출 전에 커밋된다.
     */
    public AdminDispatchSummary dispatchBatch(int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("notification.schedule.dispatch-size는 양수여야 합니다.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        AdminDispatchClaim claim = adminNotificationOutboxRecorder.claimReady(size, now);
        AdminDispatchResult sendResult = sendEachInBatches(claim.messages(), now);
        AdminDispatchResult result = claim.result().plus(sendResult);
        // 마지막 반복 호출은 대부분 0건이라 집은 게 있을 때만 남긴다.
        if (claim.claimedCount() > 0) {
            log.info(
                    "[NotificationDispatch] claimed={}, sent={}, failed={}, skipped={}",
                    claim.claimedCount(),
                    result.sent(),
                    result.failed(),
                    result.skipped());
        }
        return AdminDispatchSummary.of(claim.claimedCount(), result);
    }

    /**
     * 방금 적재한 알림을 기다리지 않고 바로 보낸다. 지목한 행이 다른 발송 경로에 이미 선점됐으면 다시 보내지 않고
     * {@code alreadyClaimed}로 센다. 호출자 트랜잭션 밖에서 불러야 한다.
     */
    public AdminDispatchResult dispatchSpecific(List<Long> outboxIds) {
        if (outboxIds.isEmpty()) {
            return AdminDispatchResult.empty();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        AdminDispatchClaim claim = adminNotificationOutboxRecorder.claimSpecific(outboxIds, now);
        AdminDispatchResult sendResult = sendEachInBatches(claim.messages(), now);
        return claim.result().plus(sendResult);
    }

    /** FCM의 일괄 요청 크기에 맞춰 메시지를 나누고 각 묶음의 성공·실패·건너뜀 결과를 합산한다. */
    private AdminDispatchResult sendEachInBatches(List<AdminDispatchMessage> messages, LocalDateTime now) {
        AdminDispatchResult total = AdminDispatchResult.empty();
        for (int start = 0; start < messages.size(); start += FCM_SEND_EACH_BATCH_SIZE) {
            int end = Math.min(start + FCM_SEND_EACH_BATCH_SIZE, messages.size());
            AdminDispatchResult batchResult = sendBatch(messages.subList(start, end), now);
            total = total.plus(batchResult);
        }
        return total;
    }

    /** 한 묶음의 푸시를 전송하고 개별 결과를 기록한다. 요청 전체가 실패하면 묶음의 outbox를 실패로 남겨 재시도할 수 있게 한다. */
    private AdminDispatchResult sendBatch(List<AdminDispatchMessage> batch, LocalDateTime now) {
        List<AdminPushSendResult> results;
        try {
            // 외부 I/O: 트랜잭션 밖에서 실행된다
            results = adminFcmClient.sendEach(batch);
        } catch (RuntimeException e) {
            // FCM 호출 자체가 실패해 묶음 전체가 실패한다. 개별 실패와 달리 외부 장애 신호다.
            log.warn("[NotificationDispatch] FCM 배치 발송 실패: size={}", batch.size(), e);
            return adminNotificationOutboxRecorder.markAllFailed(batch, now, e.getMessage());
        }
        return adminNotificationOutboxRecorder.markByResults(batch, results, now);
    }
}
