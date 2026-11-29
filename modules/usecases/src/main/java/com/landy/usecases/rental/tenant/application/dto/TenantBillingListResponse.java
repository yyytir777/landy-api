package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDateTime;
import java.util.List;

public record TenantBillingListResponse(
        Long tenantId, LocalDateTime calculatedAt, List<TenantBillingRow> items, int page, int size, boolean hasNext) {}
