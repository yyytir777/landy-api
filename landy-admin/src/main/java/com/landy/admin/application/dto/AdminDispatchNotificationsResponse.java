package com.landy.admin.application.dto;

/** 수동 대기열 발송 결과다. processed는 이 요청이 선점한 행 수이며, 전송 성공은 sent로 따로 센다. */
public record AdminDispatchNotificationsResponse(int processed, int sent, int failed, int skipped, int alreadyClaimed) {

    public static AdminDispatchNotificationsResponse from(AdminDispatchSummary summary) {
        AdminDispatchResult result = summary.result();
        return new AdminDispatchNotificationsResponse(
                summary.processedCount(), result.sent(), result.failed(), result.skipped(), result.alreadyClaimed());
    }
}
