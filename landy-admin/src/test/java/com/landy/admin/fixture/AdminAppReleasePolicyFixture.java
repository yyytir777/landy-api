package com.landy.admin.fixture;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;

/** 관리자는 배포 정책 행을 만들지 않으므로 생성 API가 없다. 단위 테스트용 행만 반사로 채운다. */
public final class AdminAppReleasePolicyFixture {

    private AdminAppReleasePolicyFixture() {}

    public static AdminAppReleasePolicy androidProduction(int latestBuildNumber, int minSupportedBuildNumber) {
        AdminAppReleasePolicy policy = BeanUtils.instantiateClass(AdminAppReleasePolicy.class);
        ReflectionTestUtils.setField(policy, "appReleasePolicyId", 1L);
        ReflectionTestUtils.setField(policy, "platform", AdminAppPlatform.ANDROID);
        ReflectionTestUtils.setField(policy, "channel", AdminAppChannel.PRODUCTION);
        ReflectionTestUtils.setField(policy, "latestBuildNumber", latestBuildNumber);
        ReflectionTestUtils.setField(policy, "latestVersion", "1.4.1");
        ReflectionTestUtils.setField(policy, "minSupportedBuildNumber", minSupportedBuildNumber);
        ReflectionTestUtils.setField(policy, "storeUrl", "https://play.google.com/store/apps/details?id=com.landy");
        ReflectionTestUtils.setField(policy, "forceUpdateTitle", "업데이트가 필요해요");
        ReflectionTestUtils.setField(policy, "forceUpdateMessage", "계속 사용하려면 업데이트해 주세요.");
        ReflectionTestUtils.setField(policy, "softUpdateTitle", "새 버전이 나왔어요");
        ReflectionTestUtils.setField(policy, "softUpdateMessage", "지금 업데이트할까요?");
        return policy;
    }
}
