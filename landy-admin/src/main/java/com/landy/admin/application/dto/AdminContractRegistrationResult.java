package com.landy.admin.application.dto;

import java.util.UUID;

/** 임차인 등록이나 영수증 재생 결과다. propertyId는 실제 임차인이 등록된 건물이다. */
public record AdminContractRegistrationResult(UUID documentId, Long tenantId, Long propertyId) {

    public AdminContractRegistrationResult(UUID documentId, Long tenantId) {
        this(documentId, tenantId, null);
    }
}
