package com.landy.usecases.sms.application.dto;

import java.time.LocalDateTime;

public record SmsTemplateResponse(
        Long smsTemplateId,
        String name,
        String body,
        LocalDateTime lastUsedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static SmsTemplateResponse of(
            Long smsTemplateId,
            String name,
            String body,
            LocalDateTime lastUsedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        return new SmsTemplateResponse(smsTemplateId, name, body, lastUsedAt, createdAt, updatedAt);
    }
}
