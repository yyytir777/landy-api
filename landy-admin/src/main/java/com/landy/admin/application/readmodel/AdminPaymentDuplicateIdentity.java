package com.landy.admin.application.readmodel;

import java.util.List;

/** 중복 납부 페이지에서 한 번에 읽은 활성 관계 정보와 삭제되지 않은 납부 ID다. */
public record AdminPaymentDuplicateIdentity(
        List<Long> paymentIds,
        String tenantName,
        String roomNumber,
        Long propertyId,
        String propertyName,
        Long userId,
        String userEmail) {}
