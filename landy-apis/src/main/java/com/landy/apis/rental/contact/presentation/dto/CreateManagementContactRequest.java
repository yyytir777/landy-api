package com.landy.apis.rental.contact.presentation.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;

public record CreateManagementContactRequest(
        @NotNull String name,
        @NotNull String phone,
        String serviceLabel,
        String memo,
        @NotNull List<@NotNull @Positive Long> propertyIds) {

    public CreateManagementContactCommand toCommand() {
        return new CreateManagementContactCommand(name, phone, serviceLabel, memo, propertyIds);
    }
}
