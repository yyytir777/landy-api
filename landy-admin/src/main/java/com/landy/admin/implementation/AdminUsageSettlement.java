package com.landy.admin.implementation;

import java.time.Clock;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminUsageAllowance;
import com.landy.admin.domain.entity.AdminUsageReservation;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.domain.type.AdminUsageReservationStatus;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;
import com.landy.admin.infra.persistence.AdminUsageAllowanceRepository;
import com.landy.admin.infra.persistence.AdminUsageReservationRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/** 관리자 결정과 동일 트랜잭션에서 원래 사용량 예약만 한 번 정산한다. 사용자 구현을 호출하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminUsageSettlement {

    private final AdminUserAccountRepository adminUserAccountRepository;
    private final AdminUsageAllowanceRepository adminUsageAllowanceRepository;
    private final AdminUsageReservationRepository adminUsageReservationRepository;
    private final AdminAlimtalkOutboxRepository adminAlimtalkOutboxRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 문서/outbox 잠금보다 먼저 계정 행을 잠근다. 탈퇴 후 운영 정산도 같은 행으로 직렬화한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAccount(Long userId) {
        adminUserAccountRepository
                .lockIncludingDeleted(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
    }

    /** UNKNOWN의 후속 확정은 아직 남아 있는 해당 업무 예약이 있을 때만 허용한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasPending(Long userId, AdminUsageFeature feature, String resourceKey) {
        Optional<AdminUsageReservation> existing =
                adminUsageReservationRepository.findByFeatureAndResourceKey(feature, resourceKey);
        return existing.filter(reservation -> reservation.getUserId().equals(userId)
                        && reservation.getStatus() == AdminUsageReservationStatus.RESERVED)
                .isPresent();
    }

    /**
     * 대행 탈퇴가 취소하는 업무의 예약을 사용자 본인 탈퇴와 같은 규칙으로 종결한다. 검수 전 문서와 제출 전(READY) 알림톡은
     * 반환하고, 제출된 뒤 결과를 기다리던 알림톡은 발송됐을 수 있으므로 소비한다. 탈퇴 뒤에는 공급자 결과·운영자 종결·등록이
     * 삭제 표시된 행에 닿지 않으므로 여기서 끝내야 재가입 계정이 남은 횟수를 온전히 이어받는다. 호출자가 사용자 행을 먼저 잠근다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleForWithdrawal(Long userId) {
        lockAccount(userId);
        for (AdminUsageReservation reservation : adminUsageReservationRepository.findAllByUserIdAndFeatureAndStatus(
                userId, AdminUsageFeature.CONTRACT_REGISTRATION, AdminUsageReservationStatus.RESERVED)) {
            settle(userId, AdminUsageFeature.CONTRACT_REGISTRATION, reservation.getResourceKey(), false);
        }
        for (AdminUsageReservation reservation : adminUsageReservationRepository.findAllByUserIdAndFeatureAndStatus(
                userId, AdminUsageFeature.ALIMTALK, AdminUsageReservationStatus.RESERVED)) {
            settle(
                    userId,
                    AdminUsageFeature.ALIMTALK,
                    reservation.getResourceKey(),
                    submitted(reservation.getResourceKey()));
        }
    }

    private boolean submitted(String resourceKey) {
        long alimtalkId;
        try {
            alimtalkId = Long.parseLong(resourceKey);
        } catch (NumberFormatException notAnAlimtalkId) {
            return false;
        }
        return adminAlimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(alimtalkId)
                .map(attempt -> attempt.getStatus() != AdminAlimtalkStatus.READY)
                .orElse(false);
    }

    /** 도입 전 업무는 소급 차감하지 않으며, 종결한 예약을 다시 소비하거나 반환하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(Long userId, AdminUsageFeature feature, String resourceKey, boolean consumed) {
        lockAccount(userId);
        Optional<AdminUsageReservation> existing =
                adminUsageReservationRepository.findByFeatureAndResourceKey(feature, resourceKey);
        if (existing.isEmpty()) return;
        AdminUsageReservation reservation = existing.get();
        if (!reservation.getUserId().equals(userId)) throw new IllegalStateException("사용량 소유자가 다릅니다.");
        if (!reservation.settle(consumed, clock.instant())) return;
        if (!reservation.isUnlimited()) {
            AdminUsageAllowance allowance = adminUsageAllowanceRepository
                    .findByUserId(userId)
                    .orElseThrow(() -> new IllegalStateException("사용량 계정이 없습니다."));
            allowance.settle(feature, consumed);
        }
    }
}
