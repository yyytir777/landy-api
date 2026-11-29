package com.landy.usecases.maintenance.application.dto;

import java.util.List;

public record MaintenanceRequestListResponse(
        List<MaintenanceRequestSummary> items, int page, int size, boolean hasNext) {}
