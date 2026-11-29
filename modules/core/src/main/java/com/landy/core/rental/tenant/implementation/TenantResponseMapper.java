package com.landy.core.rental.tenant.implementation;

import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public final class TenantResponseMapper {

    private TenantResponseMapper() {}

    public static TenantBillingSummary toTenantBillingSummary(BillingSettlement settlement) {
        ExternalTenantCollectionStatus collectionStatus = TenantContractMapper.toContract(settlement.status());
        return TenantBillingSummary.of(
                settlement.rentAmount(),
                settlement.maintenanceAmount(),
                settlement.totalCharge(),
                settlement.paidAmount(),
                settlement.remainingAmount(),
                settlement.dueDate(),
                collectionStatus);
    }
}
