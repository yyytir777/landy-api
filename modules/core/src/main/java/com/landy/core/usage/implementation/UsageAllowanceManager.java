package com.landy.core.usage.implementation;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.implementation.SubscriptionAccessReader;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.usage.domain.entity.UsageAllowance;
import com.landy.core.usage.domain.entity.UsageReservation;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.domain.type.UsageReservationStatus;
import com.landy.core.usage.implementation.port.UsageAccountPort;
import com.landy.core.usage.infra.persistence.UsageAllowanceRepository;
import com.landy.core.usage.infra.persistence.UsageReservationRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;
import com.landy.usecases.usage.application.dto.UsageAllowanceResponse;

/** user-first 잠금으로 최초 지급·업무 예약·반환을 직렬화한다. 외부 결제를 호출하지 않는다. */
@Component
@RequiredArgsConstructor
public class UsageAllowanceManager {

    private final UsageAllowanceRepository usageAllowanceRepository;
    private final UsageReservationRepository usageReservationRepository;
    private final SubscriptionAccountPort subscriptionAccountPort;
    private final SubscriptionAccessReader subscriptionAccessReader;
    private final UsageAccountPort usageAccountPort;
    private final Clock clock;

    /** 계정별 최초 제공 또는 재가입 잔량 승계를 멱등 초기화한다. */
    @Transactional
    public UsageAllowanceResponse read(Long userId) {
        UsageAllowance allowance = prepare(userId);
        SubscriptionResponse subscription = subscriptionAccessReader.read(userId);
        boolean unlimited = subscription.effectiveAccess().active();
        UsageAllowanceResponse.Allowance alimtalk = UsageAllowanceResponse.Allowance.of(
                allowance.getAlimtalkRemaining(),
                allowance.getAlimtalkReserved(),
                unlimited,
                0,
                allowance.getAlimtalkFreeLimit(),
                null);
        UsageAllowanceResponse.Allowance contract = UsageAllowanceResponse.Allowance.of(
                allowance.getContractRemaining(),
                allowance.getContractReserved(),
                unlimited,
                0,
                UsageAllowance.CONTRACT_CAP,
                null);
        return UsageAllowanceResponse.of(alimtalk, contract);
    }

    /** 임차인·문서 등 하위 행보다 사용자 행을 먼저 잠그도록 업무 시작점에서 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAccount(Long userId) {
        subscriptionAccountPort.lockActive(userId);
    }

    /** 이미 접수된 업무의 늦은 결과는 탈퇴 후에도 원래 계정 아래에서 정산할 수 있다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForSettlement(Long userId) {
        subscriptionAccountPort
                .lockIncludingDeleted(userId)
                .orElseThrow(() -> new IllegalStateException("사용량 소유 계정이 없습니다."));
    }

    /** 파일을 전송하기 전 정원을 확인한다. 실제 권한 소모는 제출 예약에서 다시 검사한다. */
    @Transactional
    public void requireCapacity(Long userId, UsageFeature feature, int quantity) {
        if (quantity < 1) throw new IllegalArgumentException("사용량은 양수여야 합니다.");
        UsageAllowance allowance = prepare(userId);
        boolean unlimited = readUnlimited(userId);
        if (!unlimited && allowance.remaining(feature) < quantity) throw exhausted(feature);
    }

    /** 업무 적재와 동일 트랜잭션에서 무료 1회 또는 현재 무제한 권한을 고정한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(Long userId, UsageFeature feature, String resourceKey) {
        UsageAllowance allowance = prepare(userId);
        Optional<UsageReservation> existing =
                usageReservationRepository.findByFeatureAndResourceKey(feature, resourceKey);
        if (existing.isPresent()) {
            if (!existing.get().getUserId().equals(userId)) throw new IllegalStateException("사용량 소유자가 다릅니다.");
            if (existing.get().getStatus() == UsageReservationStatus.RELEASED) {
                throw new IllegalStateException("반환한 업무는 새 사용량 근거 없이 재제출할 수 없습니다.");
            }
            return;
        }
        boolean unlimited = readUnlimited(userId);
        if (!unlimited && !allowance.reserve(feature)) throw exhausted(feature);
        UsageReservation reservation = UsageReservation.reserve(userId, feature, resourceKey, unlimited);
        usageReservationRepository.save(reservation);
    }

    /** 이미 접수한 업무의 확정 재원을 유지한다. 신규 요청의 구독 판정과 달리 예약 뒤 만료·확인 지연으로 취소하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean canSubmit(Long userId, UsageFeature feature, String resourceKey) {
        subscriptionAccountPort.lockActive(userId);
        Optional<UsageReservation> existing =
                usageReservationRepository.findByFeatureAndResourceKey(feature, resourceKey);
        if (existing.isEmpty()) return true; // 도입 전 이미 접수된 업무는 소급 차감하지 않는다.
        UsageReservation reservation = existing.get();
        if (!reservation.getUserId().equals(userId)) throw new IllegalStateException("사용량 소유자가 다릅니다.");
        return reservation.getStatus() == UsageReservationStatus.RESERVED;
    }

    /** 먼저 종결한 결과만 잔액에 반영한다. 기존 데이터에는 예약을 뒤늦게 만들지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(Long userId, UsageFeature feature, String resourceKey, boolean consumed) {
        lockForSettlement(userId);
        Optional<UsageReservation> existing =
                usageReservationRepository.findByFeatureAndResourceKey(feature, resourceKey);
        if (existing.isEmpty()) return;
        UsageReservation reservation = existing.get();
        if (!reservation.getUserId().equals(userId)) throw new IllegalStateException("사용량 소유자가 다릅니다.");
        if (!reservation.settle(consumed, clock.instant())) return;
        if (!reservation.isUnlimited()) {
            UsageAllowance allowance = usageAllowanceRepository
                    .findByUserId(userId)
                    .orElseThrow(() -> new IllegalStateException("사용량 계정이 없습니다."));
            allowance.settle(feature, consumed);
        }
    }

    /**
     * 탈퇴 트랜잭션이 취소하는 업무의 예약을 같은 트랜잭션에서 정산하도록 아직 열린 예약의 업무 참조를 돌려준다.
     * 탈퇴 뒤에는 공급자 결과·운영자 종결·등록이 삭제 표시된 업무 행에 닿지 않으므로, 소유 lifecycle이 업무 상태를 보고
     * 소비·반환을 정해 {@link #settle}로 종결한다. 열린 예약을 그대로 두면 재가입 계정이 그만큼 적은 횟수를 이어받는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> openReservationKeys(Long userId, UsageFeature feature) {
        lockForSettlement(userId);
        return usageReservationRepository
                .findAllByUserIdAndFeatureAndStatus(userId, feature, UsageReservationStatus.RESERVED)
                .stream()
                .map(UsageReservation::getResourceKey)
                .toList();
    }

    /** 잠금이 해제될 때까지 같은 계정의 지연 초기화·예약이 한 번씩만 반영된다. */
    private UsageAllowance prepare(Long userId) {
        subscriptionAccountPort.lockActive(userId);
        UsageAllowance allowance = usageAllowanceRepository
                .findByUserId(userId)
                .orElseGet(() -> usageAllowanceRepository.save(firstAllowance(userId)));
        return allowance;
    }

    /**
     * 초기 무료 제공량은 같은 번호의 사람에게 한 번만 준다. 탈퇴 후 같은 번호로 다시 가입하면 가장 최근에 무료 횟수를 받은
     * 탈퇴 계정의 남은 횟수를 이어받는다. 이전 계정 행은 바꾸지 않는다.
     */
    private UsageAllowance firstAllowance(Long userId) {
        for (Long withdrawn : usageAccountPort.findWithdrawnAccountsWithSamePhone(userId)) {
            Optional<UsageAllowance> previous = usageAllowanceRepository.findByUserId(withdrawn);
            if (previous.isPresent()) return UsageAllowance.continuing(userId, previous.get());
        }
        return UsageAllowance.initial(userId);
    }

    /** 기존 스토어 접근 근거가 불명확하면 무료분을 보호하고, 근거 없는 계정의 무료 이용은 원천 장애와 분리한다. */
    private boolean readUnlimited(Long userId) {
        SubscriptionResponse subscription = subscriptionAccessReader.read(userId);
        if (subscription.effectiveAccess().active()) return true;
        if ("UNKNOWN".equals(subscription.effectiveAccess().tier())
                && subscriptionAccessReader.hasPriorStoreAccessEvidence(userId)) {
            throw BusinessException.of(ErrorCode.SUBSCRIPTION_VERIFICATION_UNAVAILABLE);
        }
        return false;
    }

    /** 사용자에게 기존 임대관리 기능은 유지되는 사용량 부족을 설명한다. */
    private BusinessException exhausted(UsageFeature feature) {
        String detail = feature == UsageFeature.ALIMTALK
                ? "무료 알림톡 횟수를 모두 사용했습니다. 구독하면 무제한으로 이용할 수 있습니다."
                : "무료 계약서 등록 횟수를 모두 사용했습니다. 구독하면 무제한으로 이용할 수 있습니다.";
        return BusinessException.of(ErrorCode.USAGE_ALLOWANCE_EXHAUSTED, detail);
    }
}
