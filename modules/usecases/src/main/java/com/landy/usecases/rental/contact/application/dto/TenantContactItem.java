package com.landy.usecases.rental.contact.application.dto;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;

import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@JsonTypeName("TENANT")
public record TenantContactItem(
        @JsonProperty(required = true) String type,
        @JsonProperty(required = true) Long tenantId,
        @JsonProperty(required = true) String name,
        String phone,
        @JsonProperty(required = true) List<Long> propertyIds,
        @JsonProperty(required = true) ExternalContractType contractType,
        @JsonProperty(required = true) String roomNumber,
        LocalDate endDate,
        ExternalTenantCollectionStatus collectionStatus)
        implements ContactItem {

    public static TenantContactItem of(
            Long tenantId,
            String name,
            String phone,
            List<Long> propertyIds,
            ExternalContractType contractType,
            String roomNumber,
            LocalDate endDate,
            ExternalTenantCollectionStatus collectionStatus) {
        return new TenantContactItem(
                "TENANT", tenantId, name, phone, propertyIds, contractType, roomNumber, endDate, collectionStatus);
    }
}
