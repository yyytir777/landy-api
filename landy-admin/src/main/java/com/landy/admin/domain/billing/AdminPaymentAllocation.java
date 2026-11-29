package com.landy.admin.domain.billing;

import java.util.List;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 납부액을 임대료·관리비 몫으로 나눈 결과다. 납부 행의 {@code rent_amount}·{@code maintenance_amount}로 저장되며 사용자 경로의
 * 원장 배분과 같아야 한다.
 */
public record AdminPaymentAllocation(long rentAmount, long maintenanceAmount) {

    /** 관리비를 우선 충당하고 나머지를 임대료로 배분한다. 관리비만 청구되는 달에는 납부액 전체를 관리비로 처리한다. */
    public static AdminPaymentAllocation allocate(long amount, List<AdminChargeLine> chargeLines) {
        boolean hasRentLine = hasLine(chargeLines, AdminChargeType.RENT);
        boolean hasMaintenanceLine = hasLine(chargeLines, AdminChargeType.MAINTENANCE);
        if (!hasRentLine && !hasMaintenanceLine) {
            throw AdminException.of(AdminErrorCode.PAYMENT_NOT_BILLABLE);
        }

        long maintenanceAmount = 0L;
        if (hasMaintenanceLine) {
            long maintenanceCharge = chargeLines.stream()
                    .filter(chargeLine -> chargeLine.chargeType() == AdminChargeType.MAINTENANCE)
                    .mapToLong(AdminChargeLine::amount)
                    .sum();
            maintenanceAmount = hasRentLine ? Math.min(amount, maintenanceCharge) : amount;
        }
        return new AdminPaymentAllocation(amount - maintenanceAmount, maintenanceAmount);
    }

    private static boolean hasLine(List<AdminChargeLine> chargeLines, AdminChargeType chargeType) {
        return chargeLines.stream().anyMatch(chargeLine -> chargeLine.chargeType() == chargeType);
    }
}
