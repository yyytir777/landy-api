package com.landy.core.sms.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

@Entity
@Table(name = "sms_templates")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SmsTemplate extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sms_template_id")
    private Long smsTemplateId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "name", nullable = false, length = 40)
    private String name;

    @Column(name = "body", nullable = false, length = 1000)
    private String body;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Builder
    private SmsTemplate(final Long userId, final String name, final String body) {
        this.userId = userId;
        this.name = name;
        this.body = body;
    }

    /** 부분 수정: null인 필드는 기존 값을 유지한다. */
    public void update(String name, String body) {
        if (name != null) {
            this.name = name;
        }
        if (body != null) {
            this.body = body;
        }
    }

    public void markUsedAt(LocalDateTime usedAt) {
        this.lastUsedAt = usedAt;
    }
}
