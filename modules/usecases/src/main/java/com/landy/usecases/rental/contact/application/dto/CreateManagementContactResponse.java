package com.landy.usecases.rental.contact.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record CreateManagementContactResponse(
        @JsonProperty(required = true) Long managementContactId) {

    public static CreateManagementContactResponse of(Long managementContactId) {
        return new CreateManagementContactResponse(managementContactId);
    }
}
