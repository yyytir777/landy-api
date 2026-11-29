package com.landy.admin.application.dto;

import java.util.List;

public record AdminMaintenanceQuoteCorrectionListResponse(
        List<AdminMaintenanceQuoteCorrection> items, int page, int size, boolean hasNext) {}
