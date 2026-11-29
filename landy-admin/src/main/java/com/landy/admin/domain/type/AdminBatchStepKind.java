package com.landy.admin.domain.type;

import java.util.Map;

/**
 * 관리자 이력 화면이 Step 실행 이력에 덧붙이는 처리 형태다.
 *
 * <p>tasklet Step에는 ItemReader·ItemWriter가 없어 read/write 카운터가 구조적으로 항상 0이다. 어드민 화면에서 "0건
 * 처리"로 오독되지 않도록 형태를 함께 내려준다. commit·rollback은 tasklet에서도 반복 횟수로 의미가 있다.
 *
 * <p>Batch 메타데이터 DB에는 처리 형태가 없으므로 현재 알려진 이름만 분류하고, 삭제된 정의나 알 수 없는 과거 이력은
 * UNKNOWN으로 남긴다. 실행 모듈끼리 참조하지 않으므로 이름 목록은 landy-batch의 실제 Step 정의와
 * {@code batch-operations-contract.tsv} 대조 테스트로 맞춘다.
 */
public enum AdminBatchStepKind {
    CHUNK,
    TASKLET,
    UNKNOWN;

    private static final Map<String, AdminBatchStepKind> KINDS_BY_STEP_NAME = Map.of(
            "generateDailyNotificationByUserStep", CHUNK,
            "dispatchDailyNotificationOutboxStep", TASKLET,
            "generateDueAlimtalkOutboxByUserStep", CHUNK,
            "dispatchDueAlimtalkOutboxStep", TASKLET,
            "auditUnresolvedDispatchStep", TASKLET,
            "sendSilentWakeupStep", TASKLET,
            "deleteExpiredRefreshTokenHistoryStep", TASKLET,
            "expireMaintenanceRequestsStep", TASKLET,
            "cleanupMaintenancePhotosStep", TASKLET,
            "reconcileSubscriptionsStep", CHUNK);

    public static AdminBatchStepKind of(String stepName) {
        return KINDS_BY_STEP_NAME.getOrDefault(stepName, UNKNOWN);
    }
}
