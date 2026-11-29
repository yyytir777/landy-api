package com.landy.admin.application;

import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminPropertyListResponse;
import com.landy.admin.application.dto.AdminPropertySummary;
import com.landy.admin.application.dto.AdminTenantListResponse;
import com.landy.admin.application.dto.AdminTenantSummary;
import com.landy.admin.application.dto.AdminUpdatePropertyCommand;
import com.landy.admin.application.dto.AdminUpdatePropertyResponse;
import com.landy.admin.application.dto.AdminUserPropertyListResponse;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.implementation.AdminPropertyReader;
import com.landy.admin.implementation.AdminPropertyRemover;
import com.landy.admin.implementation.AdminPropertyUpdater;
import com.landy.admin.implementation.AdminTenantSearchReader;
import com.landy.admin.implementation.AdminUserArchiveReader;
import com.landy.admin.implementation.AdminUserReader;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminPropertyService {

    private final AdminPropertyReader adminPropertyReader;
    private final AdminUserReader adminUserReader;
    private final AdminPropertyUpdater adminPropertyUpdater;
    private final AdminPropertyRemover adminPropertyRemover;
    private final AdminTenantSearchReader adminTenantSearchReader;
    private final AdminUserArchiveReader adminUserArchiveReader;

    /** 건물 목록에 소유자 이메일과 임차인 수를 함께 제공해 관리자 검색 결과에서 운영 대상을 식별하게 한다. */
    public AdminPropertyListResponse getProperties(Long userId, Long propertyId, String keyword, Pageable pageable) {
        Page<AdminProperty> propertyPage = adminPropertyReader.findProperties(userId, propertyId, keyword, pageable);
        Map<Long, Long> tenantCounts = adminPropertyReader.getTenantCounts(propertyPage.getContent());
        Map<Long, String> userEmails = adminPropertyReader.getUserEmails(propertyPage.getContent());

        Page<AdminPropertySummary> propertySummaries = propertyPage.map(property -> AdminPropertySummary.from(
                property,
                userEmails.get(property.getUserId()),
                tenantCounts.getOrDefault(property.getPropertyId(), 0L)));
        return AdminPropertyListResponse.from(propertySummaries);
    }

    /** 사용 중인 계정은 활성 건물을, 탈퇴 계정은 탈퇴 전에 등록한 보존 건물을 읽기 전용으로 제공한다. */
    public AdminUserPropertyListResponse getUserProperties(Long userId) {
        AdminUserAccount user = adminUserReader.requireReadable(userId);
        if (user.isDeleted()) return adminUserArchiveReader.properties(user);
        List<AdminProperty> properties = adminPropertyReader.findForUser(userId);
        Map<Long, Long> tenantCounts = adminPropertyReader.getTenantCounts(properties);
        return AdminUserPropertyListResponse.from(properties, tenantCounts);
    }

    /** 경로의 건물 범위를 유지하며 소속 임차인 전체에서 검색한다. */
    public AdminTenantListResponse getPropertyTenants(
            Long propertyId, AdminTenantSearchFilter filter, Pageable pageable) {
        adminPropertyReader.getProperty(propertyId);
        AdminTenantSearchFilter scoped = new AdminTenantSearchFilter(
                null,
                filter.tenantId(),
                propertyId,
                filter.keyword(),
                filter.contractType(),
                filter.contractStatus(),
                filter.notifyEnabled(),
                filter.startDate(),
                filter.endDate());
        Page<AdminTenantSummary> tenantSummaries =
                adminTenantSearchReader.search(scoped, pageable).map(AdminTenantSummary::fromSearch);
        return AdminTenantListResponse.from(tenantSummaries);
    }

    /** 활성 건물의 이름과 주소를 수정한다. 주소 미전달은 유지하고 관리자가 명시한 주소 삭제만 null로 바꾼다. */
    @Transactional
    public AdminUpdatePropertyResponse updateProperty(Long propertyId, AdminUpdatePropertyCommand command) {
        AdminProperty property =
                adminPropertyUpdater.update(propertyId, command.name(), command.address(), command.clearAddress());
        return AdminUpdatePropertyResponse.from(property);
    }

    /** 사용자 경로의 건물 삭제와 같은 정책(마지막 건물·임차인 남은 건물 거절, 호실·정기 지출 정리)으로 건물을 삭제한다. */
    @Transactional
    public void deleteProperty(Long propertyId) {
        adminPropertyRemover.remove(propertyId);
    }
}
