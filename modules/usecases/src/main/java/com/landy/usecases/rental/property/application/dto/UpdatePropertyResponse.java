package com.landy.usecases.rental.property.application.dto;

public record UpdatePropertyResponse(Long propertyId, String name, String address) {

    public static UpdatePropertyResponse of(Long propertyId, String name, String address) {
        return new UpdatePropertyResponse(propertyId, name, address);
    }
}
