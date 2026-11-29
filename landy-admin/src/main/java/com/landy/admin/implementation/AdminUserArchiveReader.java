package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminUserPropertyListResponse;
import com.landy.admin.application.dto.AdminUserTenantSummary;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminUserArchivePropertyRow;
import com.landy.admin.application.readmodel.AdminUserArchiveTenantRow;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserArchiveQueryRepository;

/** 탈퇴 전에 생성된 소유 행의 현재 보존 내역만 읽는다. 과거 시점의 완전한 snapshot을 복원하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminUserArchiveReader {
    private final AdminUserArchiveQueryRepository adminUserArchiveQueryRepository;

    @Qualifier("adminClock") private final Clock adminClock;

    public AdminUserPropertyListResponse properties(AdminUserAccount user) {
        LocalDateTime cutoff = cutoff(user);
        List<AdminUserArchivePropertyRow> properties =
                adminUserArchiveQueryRepository.properties(user.getUserId(), cutoff);
        return AdminUserPropertyListResponse.fromArchive(properties);
    }

    public Page<AdminUserTenantSummary> tenants(
            AdminUserAccount user, AdminTenantSearchFilter filter, Pageable pageable) {
        Pageable sorted = AdminPageSort.normalize(
                pageable, Sort.by(Sort.Direction.DESC, "tenantId"), Set.of("tenantId", "createdAt"));
        LocalDateTime cutoff = cutoff(user);
        LocalDate today = LocalDate.now(adminClock);
        Page<AdminUserArchiveTenantRow> tenants =
                adminUserArchiveQueryRepository.tenants(user.getUserId(), cutoff, filter, today, sorted);
        return tenants.map(AdminUserTenantSummary::fromArchive);
    }

    private LocalDateTime cutoff(AdminUserAccount user) {
        if (!user.isDeleted()) throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        return user.getDeletedAt();
    }
}
