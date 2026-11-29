package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Set;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminTenantSearchRow;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserTenantQueryRepository;

/** 모든 임차인 검색 화면에 같은 오늘·페이지 제한·관계 정합성 규칙을 적용한다. */
@Component
@RequiredArgsConstructor
public class AdminTenantSearchReader {

    private static final Sort TENANT_SORT = Sort.by(Sort.Direction.DESC, "tenantId");

    private final AdminUserTenantQueryRepository adminUserTenantQueryRepository;

    @Qualifier("adminClock") private final Clock adminClock;

    public Page<AdminTenantSearchRow> search(AdminTenantSearchFilter filter, Pageable pageable) {
        Pageable limited = AdminPageSort.normalize(pageable, TENANT_SORT, Set.of("tenantId", "createdAt"));
        Page<AdminTenantSearchRow> page =
                adminUserTenantQueryRepository.search(filter, LocalDate.now(adminClock), limited);
        // 기존 목록과 같이 활성 임차인의 호실이 없으면 잘못된 식별정보를 내보내지 않는다.
        if (page.stream().anyMatch(row -> row.roomNumber() == null)) {
            throw AdminException.of(AdminErrorCode.INTERNAL_ERROR);
        }
        return page;
    }
}
