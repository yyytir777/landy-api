package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import com.landy.admin.application.dto.AdminUpdateReleasePolicyCommand;
import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

@Component
public class AdminReleasePolicyWriter {

    /**
     * 엔티티의 버전·최소 지원 빌드 불변식을 적용하고 잘못된 값은 릴리스 정책 오류로 변환한다. 변경은 호출 트랜잭션의 변경 감지가
     * 커밋 시 반영한다.
     */
    public AdminAppReleasePolicy changeReleaseInfo(
            AdminAppReleasePolicy policy, AdminUpdateReleasePolicyCommand request) {
        try {
            policy.changeReleaseInfo(
                    request.latestBuildNumber(),
                    request.latestVersion(),
                    request.minSupportedBuildNumber(),
                    request.storeUrl(),
                    request.forceUpdateTitle(),
                    request.forceUpdateMessage(),
                    request.softUpdateTitle(),
                    request.softUpdateMessage());
        } catch (IllegalArgumentException exception) {
            throw AdminException.of(AdminErrorCode.RELEASE_POLICY_INVALID, exception);
        }
        return policy;
    }
}
