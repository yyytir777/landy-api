package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.global.entity.AdminBaseEntity;

/** 계정에 한 번 제공한 알림톡과 최초 제공된 계약서 무료 횟수를 보관한다. */
@Entity(name = "AdminUsageAllowance")
@Table(name = "usage_allowances")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminUsageAllowance extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "usage_allowance_id")
    private Long usageAllowanceId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "alimtalk_free_limit", nullable = false, updatable = false)
    private int alimtalkFreeLimit;

    @Column(name = "alimtalk_remaining", nullable = false)
    private int alimtalkRemaining;

    @Column(name = "alimtalk_reserved", nullable = false)
    private int alimtalkReserved;

    @Column(name = "contract_remaining", nullable = false)
    private int contractRemaining;

    @Column(name = "contract_reserved", nullable = false)
    private int contractReserved;

    /** 예약을 소비 또는 반환한다. 중복 전이는 예약 엔티티가 먼저 차단한다. */
    public void settle(AdminUsageFeature feature, boolean consumed) {
        if (reserved(feature) <= 0) throw new IllegalStateException("무료 사용량 예약이 없습니다.");
        if (feature == AdminUsageFeature.ALIMTALK) {
            alimtalkReserved--;
            if (!consumed) alimtalkRemaining++;
        } else {
            contractReserved--;
            if (!consumed) contractRemaining++;
        }
    }

    public int remaining(AdminUsageFeature feature) {
        return feature == AdminUsageFeature.ALIMTALK ? alimtalkRemaining : contractRemaining;
    }

    public int reserved(AdminUsageFeature feature) {
        return feature == AdminUsageFeature.ALIMTALK ? alimtalkReserved : contractReserved;
    }
}
