package com.landy.usecases.user.application.dto;

/**
 * 임대인이 설정 화면에서 켜고 끄는 알림 스위치들이다.
 *
 * <p>앞의 넷은 <b>임대인이 받는</b> 인앱 알림·푸시이고, {@code alimtalkEnabled}는 <b>세입자에게 보내는</b>
 * 카카오 알림톡이다. 수신자가 다르지만 임대인이 한 화면에서 제어하는 값이라 같은 응답에 둔다.
 *
 * <p>{@code alimtalkEnabled}를 켜도 임차인별 설정(기본 꺼짐)을 따로 켜야 실제로 나간다. 끄면 임차인별 설정과
 * 무관하게 전부 멈춘다.
 */
public record UserNotificationSettingsResponse(
        Boolean notifyDue,
        Boolean notifyOverdue,
        Boolean notifyContractExpiry,
        Boolean notifyContractStart,
        Boolean alimtalkEnabled) {

    public static UserNotificationSettingsResponse of(
            Boolean notifyDue,
            Boolean notifyOverdue,
            Boolean notifyContractExpiry,
            Boolean notifyContractStart,
            Boolean alimtalkEnabled) {
        return new UserNotificationSettingsResponse(
                notifyDue, notifyOverdue, notifyContractExpiry, notifyContractStart, alimtalkEnabled);
    }
}
