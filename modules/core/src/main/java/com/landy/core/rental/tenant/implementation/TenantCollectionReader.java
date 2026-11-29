package com.landy.core.rental.tenant.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.Calculation;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.OutstandingBilling;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantOutstandingBilling;

/**
 * 임차인 한 명의 계약 전 기간 미정산 현황을 계산한다.
 *
 * <p>선택 월 하나를 계산하는 {@link TenantSummaryReader}와 달리 조회 월을 받지 않고 계약 시작월부터 오늘까지
 * 도래한 회차를 모두 훑는다. 상세 화면이 최신 청구 금액으로 과거 회차를 재계산하지 않도록, 회차별 금액을 그
 * 귀속월에 적용된 정책 스냅샷으로 확정해 내려주는 것이 이 서비스의 존재 이유다.
 *
 * <p>계약 기간과 무관하게 조회한다. 계약이 끝난 임차인에게 남은 연체가 가장 필요한 정보이므로, 조회 월이
 * 계약 밖이면 422를 내는 {@code TenantSummaryReader}로는 대신할 수 없다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantCollectionReader {

    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final OldestOutstandingBillingCalculator oldestOutstandingBillingCalculator;
    private final Clock clock;

    /** 남은 회차를 계산하고 다음 납부 주기가 지난 연체·일반 미납·최장 경과일을 묶어 수납 현황을 제공한다. */
    public TenantCollectionResponse getTenantCollection(Long userId, Long tenantId) {
        Tenant tenant = getAccessibleTenant(userId, tenantId);
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        LocalDate today = calculatedAt.toLocalDate();
        YearMonth currentMonth = YearMonth.from(today);
        BillingData billingData = tenantBillingDataLoader.load(userId, tenant);
        Calculation calculation = oldestOutstandingBillingCalculator.calculate(tenant, today, billingData);
        if (hasOverdue(calculation)) {
            // 이전 회차의 다음 납부일 당일부터 장기 연체다. 이때 도래한 당일 회차까지 함께 수납할 수 있도록 포함한다.
            calculation = oldestOutstandingBillingCalculator.calculateCollectible(tenant, today, billingData);
        }

        OutstandingAmounts amounts = splitAmounts(calculation);
        List<TenantOutstandingBilling> outstandingBillings = calculation.outstandingBillings().stream()
                .map(billing -> toOutstandingBilling(billing, today))
                .toList();

        return new TenantCollectionResponse(
                tenant.getTenantId(),
                calculatedAt,
                TenantContractMapper.toContract(determineStatus(tenant, today, currentMonth, billingData, amounts)),
                // 합계를 따로 세지 않고 분리 결과에서 조립해 outstandingAmount = overdue + unpaid를 계산으로 보장한다.
                amounts.overdueAmount() + amounts.unpaidAmount(),
                amounts.overdueAmount(),
                amounts.unpaidAmount(),
                outstandingBillings.size(),
                calculation
                        .oldest()
                        .map(oldest -> elapsedDays(oldest.dueDate(), today))
                        .orElse(null),
                outstandingBillings);
    }

    /** 수납 집계 전에 활성 임차인의 소유권을 확인해 다른 임대인의 미수금 정보 접근을 차단한다. */
    private Tenant getAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        return tenant;
    }

    /**
     * 다음 납부 주기가 지난 미납 회차가 있으면 도래한 잔액 전부를 연체로 묶는다. 없으면 귀속월과 무관하게
     * 일반 미납이다. 두 금액을 동시에 내리지 않아 건물 요약과 임차인 상세가 같은 대표 상태를 사용한다.
     */
    private OutstandingAmounts splitAmounts(Calculation calculation) {
        long outstandingAmount = calculation.totalOutstandingAmount();
        return hasOverdue(calculation)
                ? new OutstandingAmounts(outstandingAmount, 0L)
                : new OutstandingAmounts(0L, outstandingAmount);
    }

    /** 단일 회차 공통 정책이 판정한 장기 연체가 전체 수납 상태의 기준이다. */
    private boolean hasOverdue(Calculation calculation) {
        return calculation.outstandingBillings().stream()
                .anyMatch(billing -> billing.status() == TenantCollectionStatus.OVERDUE);
    }

    /**
     * 밀린 금액이 없을 때만 현재 귀속월의 완납 여부로 PAID와 SCHEDULED를 가른다.
     *
     * <p>현재 월이 청구 대상이 아니면 계약 종료 여부로 갈린다. 끝난 계약은 낼 것이 남지 않았으니 PAID지만,
     * 아직 시작하지 않은 계약과 첫 청구 회차가 오지 않은 계약(계약 시작일이 그 달 납부일보다 늦은 경우)을
     * 완납으로 표시하면 입주도 하지 않은 임차인이 완납으로 보인다.
     */
    private TenantCollectionStatus determineStatus(
            Tenant tenant,
            LocalDate today,
            YearMonth currentMonth,
            BillingData billingData,
            OutstandingAmounts amounts) {
        if (amounts.overdueAmount() > 0L) {
            return TenantCollectionStatus.OVERDUE;
        }
        if (amounts.unpaidAmount() > 0L) {
            return TenantCollectionStatus.UNPAID;
        }

        TenantBillingPolicy billingPolicy =
                oldestOutstandingBillingCalculator.resolveBillingPolicy(tenant, currentMonth, billingData);
        long currentMonthCharge = billingPolicy.getTotalChargeFor(tenant, currentMonth);
        if (currentMonthCharge == 0L
                && !tenant.isInContract(billingPolicy.calculateBillingReferenceDate(currentMonth))) {
            return isContractEnded(tenant, today) ? TenantCollectionStatus.PAID : TenantCollectionStatus.SCHEDULED;
        }

        // 청구액 0인 계약 중의 달(기간 일시납의 시작월 이후)은 낼 것을 다 낸 상태이므로 PAID다.
        long paidAmount = billingData.paidAmounts().getOrDefault(currentMonth, 0L);
        return paidAmount >= currentMonthCharge ? TenantCollectionStatus.PAID : TenantCollectionStatus.SCHEDULED;
    }

    /** 종료일 당일까지는 계약 중으로 보고 다음 날부터 종료 상태로 판단해 수납 상태 계산의 경계를 맞춘다. */
    private boolean isContractEnded(Tenant tenant, LocalDate today) {
        return tenant.getEndDate() != null && today.isAfter(tenant.getEndDate());
    }

    /** 계산된 회차 금액에 기준일의 경과일을 더해 미수금 상세 목록용 응답을 구성한다. */
    private TenantOutstandingBilling toOutstandingBilling(OutstandingBilling billing, LocalDate today) {
        String billingMonth = billing.billingMonth().toString();
        Integer overdueDays = elapsedDays(billing.dueDate(), today);
        return TenantOutstandingBilling.of(
                billingMonth,
                billing.dueDate(),
                // 장기 연체의 일괄 수납에 포함된 당일 회차는 미정산 목록의 UNPAID 계약을 유지한다.
                TenantContractMapper.toContract(
                        billing.status() == TenantCollectionStatus.SCHEDULED
                                ? TenantCollectionStatus.UNPAID
                                : billing.status()),
                billing.rentAmount(),
                billing.maintenanceFee(),
                billing.totalCharge(),
                billing.paidAmount(),
                billing.remainingAmount(),
                overdueDays);
    }

    /** 납부 예정일로부터의 경과일을 음수 없이 계산해 아직 지나지 않은 날짜가 마이너스 연체로 표시되지 않게 한다. */
    private Integer elapsedDays(LocalDate dueDate, LocalDate today) {
        return Math.toIntExact(Math.max(ChronoUnit.DAYS.between(dueDate, today), 0L));
    }

    private record OutstandingAmounts(long overdueAmount, long unpaidAmount) {}
}
