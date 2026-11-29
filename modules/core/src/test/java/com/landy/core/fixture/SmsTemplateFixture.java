package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.sms.domain.entity.SmsTemplate;

public final class SmsTemplateFixture {

    private SmsTemplateFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long smsTemplateId;
        private Long userId = 1L;
        private String name = "월세 안내";
        private String body = "월세 납부 안내드립니다.";
        private LocalDateTime lastUsedAt;
        private LocalDateTime createdAt;

        private Builder() {}

        public Builder smsTemplateId(Long smsTemplateId) {
            this.smsTemplateId = smsTemplateId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder body(String body) {
            this.body = body;
            return this;
        }

        public Builder lastUsedAt(LocalDateTime lastUsedAt) {
            this.lastUsedAt = lastUsedAt;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public SmsTemplate build() {
            SmsTemplate template =
                    SmsTemplate.builder().userId(userId).name(name).body(body).build();
            FixtureReflectionSupport.setField(template, "smsTemplateId", smsTemplateId);
            FixtureReflectionSupport.setField(template, "lastUsedAt", lastUsedAt);
            FixtureReflectionSupport.setBaseFields(template, createdAt, null, null);
            return template;
        }
    }
}
