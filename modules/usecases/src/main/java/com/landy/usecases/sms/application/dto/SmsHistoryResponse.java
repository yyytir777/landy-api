package com.landy.usecases.sms.application.dto;

import java.time.LocalDateTime;
import java.util.List;

public record SmsHistoryResponse(
        Long smsHistoryId,
        Long smsTemplateId,
        String title,
        String body,
        List<SmsRecipientResponse> recipients,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static SmsHistoryResponse of(
            Long smsHistoryId,
            Long smsTemplateId,
            String title,
            String body,
            List<SmsRecipientResponse> recipients,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        return new SmsHistoryResponse(smsHistoryId, smsTemplateId, title, body, recipients, createdAt, updatedAt);
    }
}
