package com.landy.admin.application;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminReleasePolicyListResponse;
import com.landy.admin.application.dto.AdminReleasePolicySummary;
import com.landy.admin.application.dto.AdminUpdateReleasePolicyCommand;
import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.implementation.AdminReleasePolicyReader;
import com.landy.admin.implementation.AdminReleasePolicyWriter;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminReleasePolicyService {

    private final AdminReleasePolicyReader adminReleasePolicyReader;
    private final AdminReleasePolicyWriter adminReleasePolicyWriter;

    /** 앱 업데이트 안내와 최소 지원 버전을 운영자가 점검할 수 있도록 삭제되지 않은 정책을 제공한다. */
    public AdminReleasePolicyListResponse getReleasePolicies(Pageable pageable) {
        Page<AdminAppReleasePolicy> releasePolicyPage = adminReleasePolicyReader.findActive(pageable);
        Page<AdminReleasePolicySummary> releasePolicySummaries = releasePolicyPage.map(AdminReleasePolicySummary::from);
        return AdminReleasePolicyListResponse.from(releasePolicySummaries);
    }

    public AdminReleasePolicyListResponse getReleasePolicies(
            AdminAppPlatform platform, AdminAppChannel channel, Pageable pageable) {
        Page<AdminReleasePolicySummary> summaries =
                adminReleasePolicyReader.findActive(platform, channel, pageable).map(AdminReleasePolicySummary::from);
        return AdminReleasePolicyListResponse.from(summaries);
    }

    /** 강제 업데이트 경계를 바꾸는 조작이라, 값 검증과 오류 변환은 기록 단계가 담당한다. */
    @Transactional
    public AdminReleasePolicySummary updateReleasePolicy(
            Long appReleasePolicyId, AdminUpdateReleasePolicyCommand command) {
        AdminAppReleasePolicy releasePolicy = adminReleasePolicyReader.requireActive(appReleasePolicyId);
        AdminAppReleasePolicy updatedPolicy = adminReleasePolicyWriter.changeReleaseInfo(releasePolicy, command);
        return AdminReleasePolicySummary.from(updatedPolicy);
    }
}
