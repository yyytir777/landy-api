package com.landy.core.rental.contact.implementation;

import java.time.YearMonth;
import java.util.ArrayList;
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
import com.landy.core.rental.property.application.dto.PropertySummaryCalculation;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.implementation.PropertySummaryCalculator;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantContractMapper;
import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;
import com.landy.usecases.rental.contact.application.dto.ContactItem;
import com.landy.usecases.rental.contact.application.dto.ContactPropertyResponse;
import com.landy.usecases.rental.contact.application.dto.ManagementContactItem;
import com.landy.usecases.rental.contact.application.dto.TenantContactItem;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/** 공유 수납 계산과 권한 필터를 적용해 서로 다른 종류의 연락처를 중복 없이 조립한다. */
@Component
@RequiredArgsConstructor
public class ContactDirectoryAssembler {

    private final PropertySummaryCalculator propertySummaryCalculator;

    /** 같은 이름에는 건물·공간·종류·ID를 보조 정렬키로 사용하고 기본 건물은 기존 이름순 첫 건물을 유지한다. */
    public ContactDirectoryResponse assemble(ContactDirectorySource source) {
        YearMonth billingMonth = YearMonth.from(source.calculatedAt());
        PropertySummaryCalculation calculation = propertySummaryCalculator.calculate(
                null, source.tenants(), billingMonth, source.calculatedAt(), source.billingDataByTenant());
        Map<Long, ExternalTenantCollectionStatus> statuses = calculation.tenantSummaries().stream()
                .collect(Collectors.toMap(
                        PropertySummaryCalculation.TenantSummary::tenantId,
                        summary -> TenantContractMapper.toContract(summary.status())));
        Map<Long, String> propertyNames =
                source.properties().stream().collect(Collectors.toMap(Property::getPropertyId, Property::getName));
        Map<Long, List<Long>> linksByContact =
                validPropertyIdsByContact(source.managementContactProperties(), propertyNames.keySet());
        List<ContactItem> contacts = new ArrayList<>();
        for (Tenant tenant : source.tenants()) {
            ExternalContractType contractType = TenantContractMapper.toContract(tenant.getContractType());
            contacts.add(TenantContactItem.of(
                    tenant.getTenantId(),
                    tenant.getName(),
                    tenant.getPhone(),
                    List.of(tenant.getPropertyId()),
                    contractType,
                    source.roomNames().get(tenant.getRoomId()),
                    tenant.getEndDate(),
                    statuses.get(tenant.getTenantId())));
        }
        for (ManagementContact contact : source.managementContacts()) {
            contacts.add(ManagementContactItem.of(
                    contact.getManagementContactId(),
                    contact.getName(),
                    contact.getPhone(),
                    linksByContact.getOrDefault(contact.getManagementContactId(), List.of()),
                    contact.getServiceLabel()));
        }
        contacts.sort(Comparator.comparing(ContactItem::name)
                .thenComparing(contact -> firstPropertyName(contact, propertyNames))
                .thenComparing(contact -> contact instanceof TenantContactItem tenant ? tenant.roomNumber() : "")
                .thenComparing(ContactItem::type)
                .thenComparing(this::contactId));
        List<ContactPropertyResponse> properties = source.properties().stream()
                .map(property -> ContactPropertyResponse.of(property.getPropertyId(), property.getName()))
                .toList();
        Long defaultPropertyId =
                properties.isEmpty() ? null : properties.getFirst().propertyId();
        return ContactDirectoryResponse.of(
                source.calculatedAt().toLocalDate(),
                billingMonth.toString(),
                source.hasRegisteredTenants(),
                defaultPropertyId,
                properties,
                List.copyOf(contacts));
    }

    /** 논리 FK의 훼손이나 삭제 경합이 있어도 다른 소유자·삭제된 건물 연결을 응답하지 않는다. */
    private Map<Long, List<Long>> validPropertyIdsByContact(
            List<ManagementContactProperty> links, Set<Long> ownedPropertyIds) {
        return links.stream()
                .filter(link -> ownedPropertyIds.contains(link.getPropertyId()))
                .collect(Collectors.groupingBy(
                        ManagementContactProperty::getManagementContactId,
                        Collectors.collectingAndThen(
                                Collectors.mapping(ManagementContactProperty::getPropertyId, Collectors.toSet()),
                                ids -> ids.stream().sorted().toList())));
    }

    /** 다중 건물 연락처도 하나의 안정적인 이름 보조키로 정렬한다. */
    private String firstPropertyName(ContactItem contact, Map<Long, String> propertyNames) {
        return contact.propertyIds().stream()
                .map(propertyNames::get)
                .sorted()
                .findFirst()
                .orElse("");
    }

    /** 종류가 같은 연락처의 숫자 ID를 최종 정렬키로 사용한다. */
    private Long contactId(ContactItem contact) {
        return switch (contact) {
            case TenantContactItem tenant -> tenant.tenantId();
            case ManagementContactItem management -> management.managementContactId();
        };
    }
}
