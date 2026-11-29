package com.landy.admin.implementation;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

@Component
@RequiredArgsConstructor
public class AdminPropertyReader {

    private static final Sort PROPERTY_SORT = Sort.by(Sort.Direction.DESC, "propertyId");

    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminTenantRepository adminTenantRepository;
    private final AdminUserReader adminUserReader;

    /** 정확 건물 ID와 literal 이름·주소 검색을 기존 사용자 범위 안에서 적용한다. */
    public Page<AdminProperty> findProperties(Long userId, Long propertyId, String keyword, Pageable pageable) {
        return adminPropertyRepository.findAllBySearchFilter(
                userId,
                propertyId,
                AdminSearchTerms.textPattern(keyword),
                AdminPageSort.normalize(pageable, PROPERTY_SORT, Set.of("propertyId", "createdAt")));
    }

    /** 사용자별 건물 화면에 삭제되지 않은 소유 건물을 이름 순서로 제공한다. */
    public List<AdminProperty> findForUser(Long userId) {
        return adminPropertyRepository.findAllByUserIdAndDeletedAtIsNullOrderByNameAsc(userId);
    }

    /** 하위 임차인을 조회하기 전에 건물이 삭제되지 않고 존재하는지 확인한다. */
    public AdminProperty getProperty(Long propertyId) {
        return adminPropertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
    }

    /** 현재 페이지의 건물별 임차인 수를 한 번에 집계한다. 건물이 없으면 빈 IN 조회를 생략한다. */
    public Map<Long, Long> getTenantCounts(List<AdminProperty> properties) {
        if (properties.isEmpty()) {
            return Map.of();
        }
        List<Long> propertyIds =
                properties.stream().map(AdminProperty::getPropertyId).toList();
        return adminTenantRepository.countAllByPropertyIds(propertyIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        AdminTenantRepository.PropertyTenantCount::getPropertyId,
                        AdminTenantRepository.PropertyTenantCount::getTenantCount));
    }

    /** 건물 목록에 필요한 소유자 ID를 중복 없이 모아 이메일을 일괄 조회한다. */
    public Map<Long, String> getUserEmails(List<AdminProperty> properties) {
        if (properties.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds =
                properties.stream().map(AdminProperty::getUserId).distinct().toList();
        return adminUserReader.findEmails(userIds);
    }
}
