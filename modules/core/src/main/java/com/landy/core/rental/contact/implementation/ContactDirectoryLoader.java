package com.landy.core.rental.contact.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.application.readmodel.ContactDirectorySource;
import com.landy.core.rental.contact.domain.entity.ManagementContact;
import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;
import com.landy.core.rental.contact.infra.persistence.ManagementContactPropertyRepository;
import com.landy.core.rental.contact.infra.persistence.ManagementContactRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

/** 건물·연락처·호실·청구 자료를 종류별로 일괄 적재하여 건물 수에 비례하는 조회를 피한다. */
@Component
@RequiredArgsConstructor
public class ContactDirectoryLoader {

    private final Clock clock;
    private final PropertyRepository propertyRepository;
    private final TenantRepository tenantRepository;
    private final RoomNameResolver roomNameResolver;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final ManagementContactRepository managementContactRepository;
    private final ManagementContactPropertyRepository managementContactPropertyRepository;

    /** 만료 계약만 연락 대상에서 제외하고 첫 계약 여부는 만료 필터 전 등록 원천으로 결정한다. */
    public ContactDirectorySource load(Long userId) {
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        List<Property> properties = propertyRepository.findAllByUserIdAndDeletedAtIsNullOrderByNameAsc(userId).stream()
                .sorted(Comparator.comparing(Property::getName).thenComparing(Property::getPropertyId))
                .toList();
        Set<Long> ownedPropertyIds =
                properties.stream().map(Property::getPropertyId).collect(Collectors.toSet());
        List<Tenant> registeredTenants = tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId);
        LocalDate today = calculatedAt.toLocalDate();
        List<Tenant> tenants = registeredTenants.stream()
                .filter(tenant -> ownedPropertyIds.contains(tenant.getPropertyId()))
                .filter(tenant ->
                        tenant.getEndDate() == null || !tenant.getEndDate().isBefore(today))
                .toList();
        List<Long> roomIds = tenants.stream().map(Tenant::getRoomId).distinct().toList();
        Map<Long, String> roomNames = roomNameResolver.resolveAll(roomIds);
        Map<Long, BillingData> billingData =
                tenantBillingDataLoader.loadThrough(userId, tenants, YearMonth.from(today));
        List<ManagementContact> contacts =
                managementContactRepository.findAllByUserIdAndDeletedAtIsNullOrderByNameAscManagementContactIdAsc(
                        userId);
        List<Long> contactIds =
                contacts.stream().map(ManagementContact::getManagementContactId).toList();
        List<ManagementContactProperty> links = contactIds.isEmpty()
                ? List.of()
                : managementContactPropertyRepository.findAllByManagementContactIdInAndDeletedAtIsNull(contactIds);
        return new ContactDirectorySource(
                calculatedAt,
                properties,
                !registeredTenants.isEmpty(),
                tenants,
                roomNames,
                billingData,
                contacts,
                links);
    }
}
