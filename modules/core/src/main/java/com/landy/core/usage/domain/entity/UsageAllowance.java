package com.landy.core.usage.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.usage.domain.type.UsageFeature;

/** 기존 알림톡 잔량과 최초 한 번 제공하는 계약서 무료 횟수를 보관한다. */
@Entity
@Table(name = "usage_allowances")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UsageAllowance extends BaseEntity {

    public static final int INITIAL_ALIMTALK = 0;
    public static final int CONTRACT_CAP = 5;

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

    /** 새 원장은 알림톡을 지급하지 않고 계약서 5회만 제공한다. */
    public static UsageAllowance initial(Long userId) {
        UsageAllowance allowance = new UsageAllowance();
        allowance.userId = userId;
        allowance.alimtalkRemaining = INITIAL_ALIMTALK;
        allowance.alimtalkFreeLimit = INITIAL_ALIMTALK;
        allowance.contractRemaining = CONTRACT_CAP;
        return allowance;
    }

    /**
     * 같은 번호로 다시 가입한 계정은 초기 제공량 대신 탈퇴 계정에 남은 무료 횟수와 알림톡 지급 정책을 이어받는다.
     *
     * <p>탈퇴 계정에 예약 중이던 업무는 그 계정 아래에서 정산되므로 예약량은 옮기지 않는다.
     */
    public static UsageAllowance continuing(Long userId, UsageAllowance withdrawn) {
        UsageAllowance allowance = new UsageAllowance();
        allowance.userId = userId;
        allowance.alimtalkRemaining = withdrawn.alimtalkRemaining;
        allowance.alimtalkFreeLimit = withdrawn.alimtalkFreeLimit;
        allowance.contractRemaining = withdrawn.contractRemaining;
        return allowance;
    }

    /** 제출할 업무 한 건의 무료분을 예약한다. 사용자 행 잠금 아래에서만 호출한다. */
    public boolean reserve(UsageFeature feature) {
        if (remaining(feature) <= 0) return false;
        if (feature == UsageFeature.ALIMTALK) {
            alimtalkRemaining--;
            alimtalkReserved++;
        } else {
            contractRemaining--;
            contractReserved++;
        }
        return true;
    }

    /** 예약을 소비 또는 반환한다. 중복 전이는 예약 엔티티가 먼저 차단한다. */
    public void settle(UsageFeature feature, boolean consumed) {
        if (reserved(feature) <= 0) throw new IllegalStateException("무료 사용량 예약이 없습니다.");
        if (feature == UsageFeature.ALIMTALK) {
            alimtalkReserved--;
            if (!consumed) alimtalkRemaining++;
        } else {
            contractReserved--;
            if (!consumed) contractRemaining++;
        }
    }

    public int remaining(UsageFeature feature) {
        return feature == UsageFeature.ALIMTALK ? alimtalkRemaining : contractRemaining;
    }

    public int reserved(UsageFeature feature) {
        return feature == UsageFeature.ALIMTALK ? alimtalkReserved : contractReserved;
    }
}
