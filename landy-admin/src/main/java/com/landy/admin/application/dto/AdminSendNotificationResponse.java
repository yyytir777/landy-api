package com.landy.admin.application.dto;

/**
 * 커스텀 알림 발송 결과.
 *
 * <p>{@code alreadyClaimed}가 0보다 크면 다른 발송 경로가 이미 그 건을 맡은 것이다. 대상이 없어 아무것도 보내지
 * 못한 경우와 응답이 같아 보이면 운영자가 재발송해 알림이 중복 생성된다.
 */
public record AdminSendNotificationResponse(
        Long notificationId, int sent, int failed, int skipped, int alreadyClaimed) {

    public static AdminSendNotificationResponse of(
            Long notificationId, int sent, int failed, int skipped, int alreadyClaimed) {
        return new AdminSendNotificationResponse(notificationId, sent, failed, skipped, alreadyClaimed);
    }
}
