package com.landy.core.usage.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.domain.type.UsageReservationStatus;

/** 발송 이력 또는 계약서 문서 한 건의 재원과 정산을 고정한다. */
@Entity
@Table(name = "usage_reservations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UsageReservation extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "usage_reservation_id")
    private Long usageReservationId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "feature", nullable = false, updatable = false, length = 32)
    private UsageFeature feature;

    @Column(name = "resource_key", nullable = false, updatable = false, length = 64)
    private String resourceKey;

    @Column(name = "unlimited", nullable = false, updatable = false)
    private boolean unlimited;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private UsageReservationStatus status;

    @Column(name = "settled_at")
    private Instant settledAt;

    /** 동일한 업무의 후속 결과가 최초 재원을 변경하지 못하도록 예약한다. */
    public static UsageReservation reserve(Long userId, UsageFeature feature, String resourceKey, boolean unlimited) {
        UsageReservation reservation = new UsageReservation();
        reservation.userId = userId;
        reservation.feature = feature;
        reservation.resourceKey = resourceKey;
        reservation.unlimited = unlimited;
        reservation.status = UsageReservationStatus.RESERVED;
        return reservation;
    }

    /** 먼저 종결한 결과를 유지하며 사용자 잔액 변경 권한을 한 번만 반환한다. */
    public boolean settle(boolean consumed, Instant now) {
        if (status != UsageReservationStatus.RESERVED) return false;
        status = consumed ? UsageReservationStatus.CONSUMED : UsageReservationStatus.RELEASED;
        settledAt = now;
        return true;
    }
}
