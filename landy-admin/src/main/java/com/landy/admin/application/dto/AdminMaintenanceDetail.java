package com.landy.admin.application.dto;

import java.util.List;

public record AdminMaintenanceDetail(
        AdminMaintenanceRequestInfo request,
        Long userId,
        String landlordLabel,
        AdminMaintenanceCounts counts,
        List<AdminMaintenancePhotoResponse> photos,
        List<AdminMaintenanceQuote> quotes,
        AdminMaintenanceDeliveryContent deliveryContent) {}
