package com.landy.admin.implementation;

import java.util.Objects;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractPropertyValues;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/** 문서 잠금을 잡은 등록 트랜잭션 안에서 건물을 선택하고 생성·수정을 임차인 등록과 함께 저장한다. */
@Component
@RequiredArgsConstructor
public class AdminContractPropertyResolver {

    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminUserAccountRepository adminUserAccountRepository;

    public Long resolve(Long userId, Long submittedPropertyId, AdminContractPropertySelection selection) {
        if (selection == null || !selection.hasChanges()) {
            return submittedPropertyId;
        }
        validate(selection);
        if (selection.newProperty() != null) {
            if (!adminUserAccountRepository.existsByUserIdAndDeletedAtIsNull(userId)) {
                throw AdminException.of(AdminErrorCode.USER_NOT_FOUND);
            }
            AdminContractPropertyValues values = selection.newProperty();
            return adminPropertyRepository
                    .save(AdminProperty.create(userId, values.name(), values.address()))
                    .getPropertyId();
        }
        Long propertyId = selection.propertyId() == null ? submittedPropertyId : selection.propertyId();
        AdminProperty property = adminPropertyRepository
                .findActiveByPropertyIdForUpdate(propertyId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw AdminException.of(AdminErrorCode.PROPERTY_FORBIDDEN);
        }
        if (selection.propertyUpdate() != null) {
            AdminContractPropertyValues values = selection.propertyUpdate();
            property.replaceInfo(values.name(), values.address());
        }
        return propertyId;
    }

    private static void validate(AdminContractPropertySelection selection) {
        if (selection.propertyId() != null && selection.propertyId() <= 0
                || selection.newProperty() != null
                        && (selection.propertyId() != null || selection.propertyUpdate() != null)) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
        validateValues(selection.propertyUpdate());
        validateValues(selection.newProperty());
    }

    private static void validateValues(AdminContractPropertyValues values) {
        if (values != null
                && (values.name() == null
                        || values.name().isBlank()
                        || values.name().codePointCount(0, values.name().length()) > 255
                        || values.address() != null
                                && values.address()
                                                .codePointCount(
                                                        0, values.address().length())
                                        > 255)) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
    }
}
