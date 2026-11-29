package com.landy.usecases.sms.application.dto;

import java.time.LocalDateTime;
import java.util.List;

public record SmsHistorySummaryResponse(
        Long smsHistoryId,
        Long smsTemplateId,
        String title,
        String bodyPreview,
        List<String> propertyNames,
        int recipientCount,
        LocalDateTime createdAt) {

    public static SmsHistorySummaryResponse of(
            Long smsHistoryId,
            Long smsTemplateId,
            String title,
            String bodyPreview,
            List<String> propertyNames,
            int recipientCount,
            LocalDateTime createdAt) {
        return new SmsHistorySummaryResponse(
                smsHistoryId, smsTemplateId, title, bodyPreview, propertyNames, recipientCount, createdAt);
    }
}
