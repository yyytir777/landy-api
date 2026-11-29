package com.landy.core.rental.tenant.implementation;

import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.core.rental.tenant.domain.type.TenantContractStatus;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

public final class TenantContractMapper {

    private TenantContractMapper() {}

    public static BillingTiming toDomain(ExternalBillingTiming value) {
        if (value == null) return null;
        return switch (value) {
            case PREPAID -> BillingTiming.PREPAID;
            case POSTPAID -> BillingTiming.POSTPAID;
        };
    }

    public static ExternalBillingTiming toContract(BillingTiming value) {
        if (value == null) return null;
        return switch (value) {
            case PREPAID -> ExternalBillingTiming.PREPAID;
            case POSTPAID -> ExternalBillingTiming.POSTPAID;
        };
    }

    public static BillingCycle toDomain(ExternalBillingCycle value) {
        if (value == null) return null;
        return switch (value) {
            case MONTHLY -> com.landy.core.rental.tenant.domain.type.BillingCycle.MONTHLY;
            case ONE_TIME -> com.landy.core.rental.tenant.domain.type.BillingCycle.ONE_TIME;
        };
    }

    public static ExternalBillingCycle toContract(BillingCycle value) {
        if (value == null) return null;
        return switch (value) {
            case MONTHLY -> com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle.MONTHLY;
            case ONE_TIME -> com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle.ONE_TIME;
        };
    }

    public static ContractType toDomain(ExternalContractType value) {
        if (value == null) return null;
        return switch (value) {
            case ROOM -> ContractType.ROOM;
            case COMMERCIAL -> ContractType.COMMERCIAL;
            case PARKING -> ContractType.PARKING;
            case OTHERS -> ContractType.OTHERS;
        };
    }

    public static ExternalContractType toContract(ContractType value) {
        if (value == null) return null;
        return switch (value) {
            case ROOM -> ExternalContractType.ROOM;
            case COMMERCIAL -> ExternalContractType.COMMERCIAL;
            case PARKING -> ExternalContractType.PARKING;
            case OTHERS -> ExternalContractType.OTHERS;
        };
    }

    public static ExternalTenantCollectionStatus toContract(TenantCollectionStatus value) {
        if (value == null) return null;
        return switch (value) {
            case PAID -> ExternalTenantCollectionStatus.PAID;
            case SCHEDULED -> ExternalTenantCollectionStatus.SCHEDULED;
            case UNPAID -> ExternalTenantCollectionStatus.UNPAID;
            case OVERDUE -> ExternalTenantCollectionStatus.OVERDUE;
        };
    }

    public static ExternalTenantContractStatus toContract(TenantContractStatus value) {
        if (value == null) return null;
        return switch (value) {
            case PAST -> ExternalTenantContractStatus.PAST;
            case CURRENT -> ExternalTenantContractStatus.CURRENT;
            case FUTURE -> ExternalTenantContractStatus.FUTURE;
        };
    }
}
