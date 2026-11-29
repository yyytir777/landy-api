package com.landy.admin.application.dto;

import java.util.List;

public record AdminMaintenanceListResponse(
        List<AdminMaintenanceSummary> requests, int page, int size, long totalElements) {}
