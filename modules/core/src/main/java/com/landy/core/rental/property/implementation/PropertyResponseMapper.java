package com.landy.core.rental.property.implementation;

import com.landy.core.rental.property.application.dto.PropertySummaryCalculation;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.tenant.implementation.TenantContractMapper;
import com.landy.usecases.rental.property.application.dto.CreatePropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public final class PropertyResponseMapper {

    private PropertyResponseMapper() {}

    public static PropertyTenantSummary toPropertyTenantSummary(
            PropertySummaryCalculation.TenantSummary summary, String roomName) {
        ExternalTenantCollectionStatus collectionStatus = TenantContractMapper.toContract(summary.status());
        ExternalBillingTiming billingTiming = TenantContractMapper.toContract(summary.billingTiming());
        ExternalBillingCycle rentBillingCycle = TenantContractMapper.toContract(summary.rentBillingCycle());
        ExternalContractType contractType = TenantContractMapper.toContract(summary.contractType());
        return PropertyTenantSummary.of(
                summary.tenantId(),
                summary.propertyId(),
                roomName,
                summary.name(),
                collectionStatus,
                summary.overdueAmount(),
                summary.outstandingAmount(),
                summary.paymentDay(),
                billingTiming,
                rentBillingCycle,
                summary.paymentDueDate(),
                summary.overdueDays(),
                summary.rentAmount(),
                summary.maintenanceFee(),
                summary.totalMonthlyCharge(),
                contractType,
                summary.parkingEnabled(),
                summary.vehicleNumber());
    }

    public static UpdatePropertyResponse toUpdatePropertyResponse(Property property) {
        return UpdatePropertyResponse.of(property.getPropertyId(), property.getName(), property.getAddress());
    }

    public static PropertyResponse toPropertyResponse(Property property) {
        return PropertyResponse.of(
                property.getPropertyId(),
                property.getName(),
                property.getAddress(),
                property.getLatitude(),
                property.getLongitude());
    }
    /** 건물 생성 응답은 식별자만 반환한다. */
    public static CreatePropertyResponse toCreatePropertyResponse(Property property) {
        return CreatePropertyResponse.of(property.getPropertyId());
    }
}
