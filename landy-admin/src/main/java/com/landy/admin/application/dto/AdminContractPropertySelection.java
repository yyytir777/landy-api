package com.landy.admin.application.dto;

/** 업로드 건물 대신 사용할 건물과 계약 등록 시 함께 반영할 건물 입력이다. */
public record AdminContractPropertySelection(
        Long propertyId, AdminContractPropertyValues propertyUpdate, AdminContractPropertyValues newProperty) {

    public boolean hasChanges() {
        return propertyId != null || propertyUpdate != null || newProperty != null;
    }
}
