package com.landy.core.notification.application.dto;

/**
 * 이번 실행이 실제로 처리한 결과다.
 *
 * <p>"아직 남은 건이 있는가"는 여기 담지 않는다. 발송 Step은 09:00과 09:10 두 번 도는데, 09:00에 실패한 행은
 * 09:10이 다시 시도하라고 만든 행이다. 그걸 09:00 시점에 잔여로 세어 Job을 실패시키면 스스로 낫는 일로
 * 운영 알림이 나간다. 잔여 판정은 발송 창이 모두 닫힌 뒤 일일 발송 점검 Job이 한 번만 한다.
 */
public record DispatchSummary(int processedCount, DispatchResult result) {

    public static DispatchSummary of(int processedCount, DispatchResult result) {
        return new DispatchSummary(processedCount, result);
    }
}
