package com.landy.admin.implementation;

import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAppReleasePolicyRepository;

@Component
@RequiredArgsConstructor
public class AdminReleasePolicyReader {

    private static final Sort RELEASE_POLICY_SORT = Sort.by(Sort.Direction.DESC, "appReleasePolicyId");
    private static final Set<String> SORT_FIELDS = Set.of("appReleasePolicyId", "createdAt", "updatedAt");

    private final AdminAppReleasePolicyRepository adminAppReleasePolicyRepository;

    /** 삭제되지 않은 앱 릴리스 정책을 최신 ID 순으로 최대 100건씩 제공한다. */
    public Page<AdminAppReleasePolicy> findActive(Pageable pageable) {
        Pageable pageRequest = AdminPageSort.normalize(pageable, RELEASE_POLICY_SORT, SORT_FIELDS);
        return adminAppReleasePolicyRepository.findAllByDeletedAtIsNull(pageRequest);
    }

    /** 플랫폼·채널 조건과 정렬을 페이지 분할 전에 적용해 전체 결과와 총수가 같은 범위를 나타내게 한다. */
    public Page<AdminAppReleasePolicy> findActive(
            AdminAppPlatform platform, AdminAppChannel channel, Pageable pageable) {
        return adminAppReleasePolicyRepository.findAllByAdminFilter(
                platform, channel, AdminPageSort.normalize(pageable, RELEASE_POLICY_SORT, SORT_FIELDS));
    }

    /** 수정 대상 정책이 삭제되지 않고 존재하는지 확인하며 누락을 정책 없음 오류로 처리한다. */
    public AdminAppReleasePolicy requireActive(Long id) {
        return adminAppReleasePolicyRepository
                .findByAppReleasePolicyIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.RELEASE_POLICY_NOT_FOUND));
    }
}
