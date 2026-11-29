package com.landy.batch.subscription.infra.batch.reconciliation;

import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.subscription.application.SubscriptionReconciliationService;

/** 사용자 한 명의 공급자 장애가 다른 사용자의 갱신 복구를 중단하지 않도록 격리한다. */
@Slf4j
@RequiredArgsConstructor
public class SubscriptionReconciliationWriter implements ItemWriter<Long>, StepExecutionListener {

    public static final String SUBSCRIPTION_RECONCILIATION_WRITER_NAME = "subscriptionReconciliationWriter";

    private final SubscriptionReconciliationService subscriptionReconciliationService;
    private long failed;

    @Override
    public void write(Chunk<? extends Long> chunk) {
        for (Long userId : chunk) {
            try {
                subscriptionReconciliationService.reconcile(userId);
            } catch (RuntimeException failure) {
                failed++;
                // 공급자 예외 원문에 customer 정보가 있을 수 있어 stacktrace·메시지를 기록하지 않는다.
                log.warn(
                        "사용자 구독 재확인 실패: userId={}, type={}",
                        userId,
                        failure.getClass().getSimpleName());
            }
        }
    }

    @Override
    public ExitStatus afterStep(StepExecution execution) {
        log.info(
                "구독 동기화 Batch 종료: read={}, failed={}, status={}",
                execution.getReadCount(),
                failed,
                execution.getStatus());
        if (execution.getStatus() == BatchStatus.COMPLETED && failed > 0) {
            return ExitStatus.FAILED.addExitDescription("failedUsers=" + failed);
        }
        return null;
    }
}
