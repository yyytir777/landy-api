package com.landy.usecases.sms.application.dto;

import java.util.List;

public record SmsTemplateListResponse(List<SmsTemplateResponse> items) {

    public static SmsTemplateListResponse of(List<SmsTemplateResponse> items) {
        return new SmsTemplateListResponse(items);
    }
}
