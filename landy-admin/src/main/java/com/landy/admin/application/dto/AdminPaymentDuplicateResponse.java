package com.landy.admin.application.dto;

import java.util.List;

public record AdminPaymentDuplicateResponse(
        List<AdminPaymentDuplicateGroup> groups, int page, int size, long totalElements) {}
