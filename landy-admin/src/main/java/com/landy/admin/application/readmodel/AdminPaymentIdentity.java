package com.landy.admin.application.readmodel;

/** 납부 페이지에서 활성 관계만 일괄 조회한 식별정보다. 삭제된 임차인의 납부 자체는 보존한다. */
public record AdminPaymentIdentity(
        Long paymentId, Long propertyId, String propertyName, String tenantName, String roomNumber, String userEmail) {}
