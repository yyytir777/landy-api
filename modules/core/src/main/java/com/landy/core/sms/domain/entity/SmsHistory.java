package com.landy.core.sms.domain.entity;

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

/**
 * 문자앱 실행을 위해 구성한 발송 이력.
 *
 * <p>서버는 실제 문자 발송 여부를 알 수 없으므로 성공/실패 상태를 저장하지 않는다.
 * {@code smsTemplateId}는 nullable 논리 참조이며, 템플릿이 soft delete 돼도 이력은 유지된다.
 */
@Entity
@Table(name = "sms_histories")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SmsHistory extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sms_history_id")
    private Long smsHistoryId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "sms_template_id")
    private Long smsTemplateId;

    @Column(name = "title", nullable = false, length = 60)
    private String title;

    /** 문자앱에 전달한 발송 본문이다. */
    @Column(name = "body", nullable = false, length = 1000)
    private String body;

    @Builder
    private SmsHistory(final Long userId, final Long smsTemplateId, final String title, final String body) {
        this.userId = userId;
        this.smsTemplateId = smsTemplateId;
        this.title = title;
        this.body = body;
    }
}
