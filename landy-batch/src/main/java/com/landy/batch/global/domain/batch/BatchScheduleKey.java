package com.landy.batch.global.domain.batch;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 날짜 기반 Batch trigger의 식별자와 기본 스케줄이다.
 *
 * <p>기본값은 DB에 행이 없을 때만 쓰는 fallback이다. 운영 값은 {@code batch_schedules} 행이 소유하고, 어드민이 바꾸면
 * 모든 인스턴스가 같은 행을 읽어 수렴한다.
 *
 * <p>landy-admin은 같은 키를 표시 이름과 함께 따로 가진다. 실행 모듈끼리 참조하지 않으므로 키·Job 이름은
 * {@code batch-operations-contract.tsv}와 마이그레이션 대조 테스트로 맞춘다.
 */
@Getter
@RequiredArgsConstructor
public enum BatchScheduleKey {
    DAILY_NOTIFICATION("0 0 9 * * *"),
    // 재시작은 09:10 한 번만 둔다. 일시적 장애와 발화 시각의 부재를 덮는 것이 목적이고,
    // 그 뒤로도 끝나지 않은 날은 사람이 봐야 하는 사건이라 알람과 실행 이력·로그 조사가 맡는다.
    DAILY_NOTIFICATION_RETRY("0 10 9 * * *"),
    // 마감은 08:55이다. 09:00 임대인 푸시 Job과 단일 worker를 두고 경합하지 않기 위해서이고,
    // 세입자에게 가는 안내라 "늦게라도 보낸다"보다 "그날 못 보내면 보내지 않는다"가 맞기 때문이다.
    DUE_ALIMTALK("0 20 8 * * *"),
    // 재시작은 일일 알림과 같이 한 번만 둔다. 세입자별 저장 실패는 이미 격리되므로 재시작이 구하는 것은
    // "실행 자체가 죽어 READY가 남거나 대상을 못 훑은 경우"뿐이고, 그건 한 번이면 충분하다.
    // 08:55에 닫던 창의 마지막 슬롯은 마감과 겹쳐 구조적으로 발송이 불가능했다.
    DUE_ALIMTALK_RETRY("0 30 8 * * *"),
    // 알림톡 마감(08:55)과 알림 재시작(09:10)이 모두 지난 뒤에 한 번 본다. 각 발송 Job은 "이번 실행이
    // 실패시킨 건"만 판정하고, "아직 남은 건이 있는가"는 여기서만 판정한다. 재시작이 처리할 몫을 그 시점에
    // 잔여로 세면 스스로 낫는 일로 운영 알림이 나가기 때문이다. 재시작은 두지 않는다. 읽기만 하므로
    // 하루를 걸러도 다음 날이 같은 것을 본다.
    DAILY_DISPATCH_AUDIT("0 0 10 * * *"),
    // 중복 방지가 없는 토픽 푸시라 재시작이 곧 전원 재발송이다.
    SILENT_WAKEUP("0 0 5 * * *"),
    // 하루를 걸러도 다음 날이 더 많이 지운다.
    REFRESH_TOKEN_HISTORY_CLEANUP("0 0 3 * * *"),
    // 처리 지연은 다음 실행에서 따라잡고, 항목 실패·처리 상한은 별도 Job 실패로 남긴다.
    MAINTENANCE_REQUEST_EXPIRY("0 30 3 * * *"),
    MAINTENANCE_PHOTO_CLEANUP("0 0 4 * * *"),
    SUBSCRIPTION_RECONCILIATION("30 */5 * * * *");

    private final String defaultCronExpression;

    /** 반복 복구 Job은 배포 예측 창 대신 실제 실행 상태와 종료 대기로 보호한다. */
    public boolean requiresDeployPrediction() {
        return this != SUBSCRIPTION_RECONCILIATION;
    }
}
