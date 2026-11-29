package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.vo.MaintenanceQuoteResponse;

public record AdminMaintenanceQuoteCorrection(
        Long correctionId,
        Long quoteId,
        int revision,
        String reason,
        MaintenanceQuoteResponse before,
        MaintenanceQuoteResponse after,
        Long correctedByUserId,
        LocalDateTime correctedAt) {}
