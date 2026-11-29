package com.landy.admin.domain.entity;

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

import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.domain.type.AdminUsageReservationStatus;
import com.landy.admin.global.entity.AdminBaseEntity;

/** 발송 이력 또는 계약서 문서 한 건의 재원과 정산을 고정한다. */
@Entity(name = "AdminUsageReservation")
@Table(name = "usage_reservations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminUsageReservation extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "usage_reservation_id")
    private Long usageReservationId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "feature", nullable = false, updatable = false, length = 32)
    private AdminUsageFeature feature;

    @Column(name = "resource_key", nullable = false, updatable = false, length = 64)
    private String resourceKey;

    @Column(name = "unlimited", nullable = false, updatable = false)
    private boolean unlimited;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AdminUsageReservationStatus status;

    @Column(name = "settled_at")
    private Instant settledAt;

    /** 먼저 종결한 결과를 유지하며 사용자 잔액 변경 권한을 한 번만 반환한다. */
    public boolean settle(boolean consumed, Instant now) {
        if (status != AdminUsageReservationStatus.RESERVED) return false;
        status = consumed ? AdminUsageReservationStatus.CONSUMED : AdminUsageReservationStatus.RELEASED;
        settledAt = now;
        return true;
    }
}
