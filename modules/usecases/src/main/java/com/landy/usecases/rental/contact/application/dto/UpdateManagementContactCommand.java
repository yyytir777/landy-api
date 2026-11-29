package com.landy.usecases.rental.contact.application.dto;

import java.util.List;

public record UpdateManagementContactCommand(
        String name,
        String phone,
        String serviceLabel,
        String memo,
        Boolean clearServiceLabel,
        Boolean clearMemo,
        List<Long> propertyIds) {}
