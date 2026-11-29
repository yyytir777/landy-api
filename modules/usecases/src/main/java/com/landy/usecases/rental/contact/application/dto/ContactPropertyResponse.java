package com.landy.usecases.rental.contact.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ContactPropertyResponse(
        @JsonProperty(required = true) Long propertyId,
        @JsonProperty(required = true) String name) {

    public static ContactPropertyResponse of(Long propertyId, String name) {
        return new ContactPropertyResponse(propertyId, name);
    }
}
