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
 * 발송 시점의 수신자 스냅샷.
 *
 * <p>임차인이 나중에 삭제·수정돼도 이력이 그대로 남아야 하므로 이름·호실·건물명을 발송 시점 값으로 복사 저장한다.
 * {@code tenantId} / {@code propertyId}는 참조용 논리 FK일 뿐, 표시값은 이 행이 들고 있는 스냅샷을 쓴다.
 */
@Entity
@Table(name = "sms_recipients")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SmsRecipient extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sms_recipient_id")
    private Long smsRecipientId;

    @Column(name = "sms_history_id", nullable = false)
    private Long smsHistoryId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "property_name", nullable = false, length = 100)
    private String propertyName;

    @Column(name = "tenant_name", nullable = false, length = 50)
    private String tenantName;

    @Column(name = "room_number", nullable = false)
    private String roomNumber;

    @Builder
    private SmsRecipient(
            final Long smsHistoryId,
            final Long tenantId,
            final Long propertyId,
            final String propertyName,
            final String tenantName,
            final String roomNumber) {
        this.smsHistoryId = smsHistoryId;
        this.tenantId = tenantId;
        this.propertyId = propertyId;
        this.propertyName = propertyName;
        this.tenantName = tenantName;
        this.roomNumber = roomNumber;
    }
}
