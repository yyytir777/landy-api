package com.landy.core.rental.contact.application.readmodel;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.landy.core.rental.contact.domain.entity.ManagementContact;
import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;

/** 한 조회에서 일괄 적재한 연락처 원천이다. 아직 공개 응답이나 권한 없는 연결을 포함하지 않는다. */
public record ContactDirectorySource(
        LocalDateTime calculatedAt,
        List<Property> properties,
        boolean hasRegisteredTenants,
        List<Tenant> tenants,
        Map<Long, String> roomNames,
        Map<Long, BillingData> billingDataByTenant,
        List<ManagementContact> managementContacts,
        List<ManagementContactProperty> managementContactProperties) {}
