package com.landy.usecases.maintenance.application.dto;

import java.util.List;

public record MaintenanceRequestDetail(
        MaintenanceRequestInfo request,
        MaintenanceCounts counts,
        List<MaintenancePhotoResponse> photos,
        List<MaintenanceQuoteDetail> quotes) {}
