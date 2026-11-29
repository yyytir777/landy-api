package com.landy.usecases.rental.property.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record PropertyResponse(
        Long propertyId,
        String name,
        String address,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double latitude,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double longitude) {
    public static PropertyResponse of(Long propertyId, String name, String address, Double latitude, Double longitude) {
        return new PropertyResponse(propertyId, name, address, latitude, longitude);
    }
}
