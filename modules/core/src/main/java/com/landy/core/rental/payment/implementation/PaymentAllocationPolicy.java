package com.landy.core.rental.payment.implementation;

import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Component;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 납부의 임대료·관리비 몫을 명시 요청 또는 청구 라인 기반 관리비 우선 규칙으로 확정한다. */
@Component
public class PaymentAllocationPolicy {

    /** 임차인의 해당 귀속월 청구 항목을 계산해 납부액을 임대료·관리비로 나누는 공통 규칙에 전달한다. */
    public Allocation resolve(
            Tenant tenant,
            TenantBillingPolicy billingPolicy,
            YearMonth billingMonth,
            long amount,
            Long requestedRentAmount,
            Long requestedMaintenanceAmount) {
        List<ChargeLine> chargeLines = billingPolicy.billableChargeLines(tenant, billingMonth);
        return resolve(amount, requestedRentAmount, requestedMaintenanceAmount, chargeLines);
    }

    /** 명시적 배분이 없으면 기본 배분을 계산하고, 배분을 지정했으면 합계와 청구 항목의 정합성을 검증한다. */
    public Allocation resolve(
            long amount, Long requestedRentAmount, Long requestedMaintenanceAmount, List<ChargeLine> chargeLines) {
        if (requestedRentAmount == null && requestedMaintenanceAmount == null) {
            return allocate(amount, chargeLines);
        }
        validateExplicitAllocation(amount, requestedRentAmount, requestedMaintenanceAmount, chargeLines);
        return new Allocation(requestedRentAmount, requestedMaintenanceAmount);
    }

    /** 관리비를 우선 충당하고 나머지를 임대료로 배분한다. 관리비만 청구되는 달에는 납부액 전체를 관리비로 처리한다. */
    public Allocation allocate(long amount, List<ChargeLine> chargeLines) {
        boolean hasRentLine = hasLine(chargeLines, ChargeType.RENT);
        boolean hasMaintenanceLine = hasLine(chargeLines, ChargeType.MAINTENANCE);
        if (!hasRentLine && !hasMaintenanceLine) {
            throw BusinessException.of(ErrorCode.PAYMENT_NOT_BILLABLE);
        }

        long maintenanceAmount = 0L;
        if (hasMaintenanceLine) {
            long maintenanceCharge = chargeLines.stream()
                    .filter(chargeLine -> chargeLine.chargeType() == ChargeType.MAINTENANCE)
                    .mapToLong(ChargeLine::amount)
                    .sum();
            maintenanceAmount = hasRentLine ? Math.min(amount, maintenanceCharge) : amount;
        }
        return new Allocation(amount - maintenanceAmount, maintenanceAmount);
    }

    /** 배분액의 누락·음수·합계 불일치와 없는 청구 항목에 대한 배분을 차단해 납부 합계와 세부 금액을 일치시킨다. */
    private void validateExplicitAllocation(
            long amount, Long rentAmount, Long maintenanceAmount, List<ChargeLine> chargeLines) {
        if (rentAmount == null
                || maintenanceAmount == null
                || rentAmount < 0L
                || maintenanceAmount < 0L
                || rentAmount + maintenanceAmount != amount
                || rentAmount > 0L && !hasLine(chargeLines, ChargeType.RENT)
                || maintenanceAmount > 0L && !hasLine(chargeLines, ChargeType.MAINTENANCE)) {
            throw BusinessException.of(ErrorCode.PAYMENT_ALLOCATION_INVALID);
        }
    }

    /** 해당 귀속월에 실제로 존재하는 청구 항목인지 확인해 청구가 없는 임대료·관리비로의 배분을 막는다. */
    private boolean hasLine(List<ChargeLine> chargeLines, ChargeType chargeType) {
        return chargeLines.stream().anyMatch(chargeLine -> chargeLine.chargeType() == chargeType);
    }

    public record Allocation(long rentAmount, long maintenanceAmount) {}
}
