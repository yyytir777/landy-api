package com.landy.usecases.rental.contact.application.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("MANAGEMENT")
public record ManagementContactItem(
        @JsonProperty(required = true) String type,
        @JsonProperty(required = true) Long managementContactId,
        @JsonProperty(required = true) String name,
        @JsonProperty(required = true) String phone,
        @JsonProperty(required = true) List<Long> propertyIds,
        String serviceLabel)
        implements ContactItem {

    public static ManagementContactItem of(
            Long managementContactId, String name, String phone, List<Long> propertyIds, String serviceLabel) {
        return new ManagementContactItem("MANAGEMENT", managementContactId, name, phone, propertyIds, serviceLabel);
    }
}
