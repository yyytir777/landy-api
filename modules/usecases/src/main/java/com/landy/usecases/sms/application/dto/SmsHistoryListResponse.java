package com.landy.usecases.sms.application.dto;

import java.util.List;

public record SmsHistoryListResponse(List<SmsHistorySummaryResponse> items, int page, int size, boolean hasNext) {

    public static SmsHistoryListResponse of(
            List<SmsHistorySummaryResponse> items, int page, int size, boolean hasNext) {
        return new SmsHistoryListResponse(items, page, size, hasNext);
    }
}
