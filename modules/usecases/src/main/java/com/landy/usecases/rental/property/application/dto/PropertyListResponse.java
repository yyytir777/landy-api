package com.landy.usecases.rental.property.application.dto;

import java.util.List;

public record PropertyListResponse(List<PropertyResponse> items) {

    public static PropertyListResponse of(List<PropertyResponse> items) {
        return new PropertyListResponse(items);
    }
}
