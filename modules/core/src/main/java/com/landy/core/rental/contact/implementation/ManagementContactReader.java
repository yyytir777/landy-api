package com.landy.core.rental.contact.implementation;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.domain.entity.ManagementContact;
import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;
import com.landy.core.rental.contact.infra.persistence.ManagementContactPropertyRepository;
import com.landy.core.rental.contact.infra.persistence.ManagementContactRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;

/** 본인 관리 연락처만 읽고 활성 소유 건물 연결만 상세에 노출한다. */
@Component
@RequiredArgsConstructor
public class ManagementContactReader {

    private final ManagementContactRepository managementContactRepository;
    private final ManagementContactPropertyRepository managementContactPropertyRepository;
    private final PropertyRepository propertyRepository;

    /** 삭제·타인 소유 연락처를 같은 없음 오류로 처리한다. */
    public ManagementContactResponse getManagementContact(Long userId, Long managementContactId) {
        ManagementContact contact = managementContactRepository
                .findByManagementContactIdAndUserIdAndDeletedAtIsNull(managementContactId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND));
        return toResponse(contact);
    }

    /** 이미 검증한 연락처에 현재 활성 연결 건물과 감사 시각을 결합한다. */
    public ManagementContactResponse toResponse(ManagementContact contact) {
        List<ManagementContactProperty> links =
                managementContactPropertyRepository.findAllByManagementContactIdAndDeletedAtIsNull(
                        contact.getManagementContactId());
        List<Long> linkedPropertyIds =
                links.stream().map(ManagementContactProperty::getPropertyId).toList();
        List<Property> linkedProperties = linkedPropertyIds.isEmpty()
                ? List.of()
                : propertyRepository.findAllByPropertyIdInAndDeletedAtIsNull(linkedPropertyIds);
        Set<Long> ownedPropertyIds = linkedProperties.stream()
                .filter(property -> property.getUserId().equals(contact.getUserId()))
                .map(Property::getPropertyId)
                .collect(Collectors.toSet());
        List<Long> propertyIds = ownedPropertyIds.stream().sorted().toList();
        return ManagementContactResponse.of(
                contact.getManagementContactId(),
                contact.getName(),
                contact.getPhone(),
                contact.getServiceLabel(),
                contact.getMemo(),
                propertyIds,
                contact.getCreatedAt(),
                contact.getUpdatedAt());
    }
}
