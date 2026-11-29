package com.landy.usecases.rental.contact.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ManagementContactResponse(
        @JsonProperty(required = true) Long managementContactId,
        @JsonProperty(required = true) String name,
        @JsonProperty(required = true) String phone,
        String serviceLabel,
        String memo,
        @JsonProperty(required = true) List<Long> propertyIds,
        @JsonProperty(required = true) LocalDateTime createdAt,
        @JsonProperty(required = true) LocalDateTime updatedAt) {

    public static ManagementContactResponse of(
            Long managementContactId,
            String name,
            String phone,
            String serviceLabel,
            String memo,
            List<Long> propertyIds,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        return new ManagementContactResponse(
                managementContactId, name, phone, serviceLabel, memo, propertyIds, createdAt, updatedAt);
    }
}
