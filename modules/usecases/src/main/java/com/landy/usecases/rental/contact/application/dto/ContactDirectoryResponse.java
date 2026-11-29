package com.landy.usecases.rental.contact.application.dto;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ContactDirectoryResponse(
        @JsonProperty(required = true) LocalDate asOfDate,
        @JsonProperty(required = true) String billingMonth,
        @JsonProperty(required = true) boolean hasRegisteredTenants,
        Long defaultPropertyId,
        @JsonProperty(required = true) List<ContactPropertyResponse> properties,
        @JsonProperty(required = true) List<ContactItem> items) {

    public static ContactDirectoryResponse of(
            LocalDate asOfDate,
            String billingMonth,
            boolean hasRegisteredTenants,
            Long defaultPropertyId,
            List<ContactPropertyResponse> properties,
            List<ContactItem> items) {
        return new ContactDirectoryResponse(
                asOfDate, billingMonth, hasRegisteredTenants, defaultPropertyId, properties, items);
    }
}
