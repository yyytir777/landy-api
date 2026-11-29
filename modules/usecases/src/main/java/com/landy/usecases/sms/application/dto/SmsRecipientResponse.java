package com.landy.usecases.sms.application.dto;

/** 발송 시점 스냅샷 값을 그대로 돌려준다. 임차인이 이후에 수정·삭제돼도 이력은 바뀌지 않는다. */
public record SmsRecipientResponse(
        Long tenantId, String name, String roomNumber, Long propertyId, String propertyName) {

    public static SmsRecipientResponse of(
            Long tenantId, String name, String roomNumber, Long propertyId, String propertyName) {
        return new SmsRecipientResponse(tenantId, name, roomNumber, propertyId, propertyName);
    }
}
