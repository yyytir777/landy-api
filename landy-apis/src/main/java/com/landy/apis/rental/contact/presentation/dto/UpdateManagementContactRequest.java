package com.landy.apis.rental.contact.presentation.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;

public record UpdateManagementContactRequest(
        String name,
        String phone,
        String serviceLabel,
        String memo,
        Boolean clearServiceLabel,
        Boolean clearMemo,
        List<@NotNull @Positive Long> propertyIds) {

    public UpdateManagementContactCommand toCommand() {
        return new UpdateManagementContactCommand(
                name, phone, serviceLabel, memo, clearServiceLabel, clearMemo, propertyIds);
    }
}
