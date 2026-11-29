package com.landy.admin.presentation.dto;

import java.time.LocalDateTime;

import jakarta.validation.constraints.NotNull;

import com.landy.admin.domain.type.MaintenanceDeliveryChannel;

public record AdminMaintenanceDeliveryRequest(
        @NotNull LocalDateTime sentAt, @NotNull MaintenanceDeliveryChannel deliveryChannel) {}
