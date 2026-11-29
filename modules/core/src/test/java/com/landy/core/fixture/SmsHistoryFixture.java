package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.sms.domain.entity.SmsHistory;

public final class SmsHistoryFixture {

    private SmsHistoryFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long smsHistoryId;
        private Long userId = 1L;
        private Long smsTemplateId;
        private String body = "월세 납부 안내드립니다.";
        private LocalDateTime createdAt;

        private Builder() {}

        public Builder smsHistoryId(Long smsHistoryId) {
            this.smsHistoryId = smsHistoryId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder smsTemplateId(Long smsTemplateId) {
            this.smsTemplateId = smsTemplateId;
            return this;
        }

        public Builder body(String body) {
            this.body = body;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public SmsHistory build() {
            SmsHistory history = SmsHistory.builder()
                    .userId(userId)
                    .smsTemplateId(smsTemplateId)
                    .title("월세 안내")
                    .body(body)
                    .build();
            FixtureReflectionSupport.setField(history, "smsHistoryId", smsHistoryId);
            FixtureReflectionSupport.setBaseFields(history, createdAt, null, null);
            return history;
        }
    }
}
