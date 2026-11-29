package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.sms.domain.entity.SmsRecipient;

public final class SmsRecipientFixture {

    private SmsRecipientFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long smsRecipientId;
        private Long smsHistoryId = 1L;
        private Long tenantId = 1L;
        private Long propertyId = 1L;
        private String propertyName = "서초 빌라";
        private LocalDateTime createdAt;

        private Builder() {}

        public Builder smsRecipientId(Long smsRecipientId) {
            this.smsRecipientId = smsRecipientId;
            return this;
        }

        public Builder smsHistoryId(Long smsHistoryId) {
            this.smsHistoryId = smsHistoryId;
            return this;
        }

        public Builder tenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder propertyId(Long propertyId) {
            this.propertyId = propertyId;
            return this;
        }

        public Builder propertyName(String propertyName) {
            this.propertyName = propertyName;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public SmsRecipient build() {
            SmsRecipient recipient = SmsRecipient.builder()
                    .smsHistoryId(smsHistoryId)
                    .tenantId(tenantId)
                    .propertyId(propertyId)
                    .propertyName(propertyName)
                    .tenantName("홍길동")
                    .roomNumber("101")
                    .build();
            FixtureReflectionSupport.setField(recipient, "smsRecipientId", smsRecipientId);
            FixtureReflectionSupport.setBaseFields(recipient, createdAt, null, null);
            return recipient;
        }
    }
}
