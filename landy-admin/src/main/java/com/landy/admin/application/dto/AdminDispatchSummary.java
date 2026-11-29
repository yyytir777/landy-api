package com.landy.admin.application.dto;

/**
 * 관리자 수동 dispatch 한 묶음이 실제로 처리한 결과다. {@code processedCount}는 선점한 outbox 행 수다.
 *
 * <p>"아직 남은 건이 있는가"는 담지 않는다. 잔여 판정은 발송 창이 모두 닫힌 뒤 배치의 일일 발송 점검 Job이 한 번만 한다.
 */
public record AdminDispatchSummary(int processedCount, AdminDispatchResult result) {

    public static AdminDispatchSummary of(int processedCount, AdminDispatchResult result) {
        return new AdminDispatchSummary(processedCount, result);
    }
}
