package com.landy.usecases.rental.contact.application.dto;

import java.util.List;

public record CreateManagementContactCommand(
        String name, String phone, String serviceLabel, String memo, List<Long> propertyIds) {}
