package com.landy.usecases.rental.property.application.dto;

public record CreatePropertyResponse(Long propertyId) {

    public static CreatePropertyResponse of(Long propertyId) {
        return new CreatePropertyResponse(propertyId);
    }
}
