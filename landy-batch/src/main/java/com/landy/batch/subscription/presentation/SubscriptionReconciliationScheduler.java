package com.landy.batch.subscription.presentation;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;
import com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobLauncher;

/** RevenueCat 사용이 켜진 실행에서만 DB 예약에 따른 5분 복구 Job을 시작한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "revenuecat.enabled", havingValue = "true")
public class SubscriptionReconciliationScheduler implements BatchTriggerTaskProvider {

    private final SubscriptionReconciliationJobLauncher subscriptionReconciliationJobLauncher;
    private final ScheduledBatchTrigger scheduledBatchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(new BatchTriggerTask(BatchScheduleKey.SUBSCRIPTION_RECONCILIATION, this::runReconciliation));
    }

    public void runReconciliation() {
        scheduledBatchTrigger.triggerWindow(
                "subscription-reconciliation", "구독 동기화", subscriptionReconciliationJobLauncher::launch);
    }
}
