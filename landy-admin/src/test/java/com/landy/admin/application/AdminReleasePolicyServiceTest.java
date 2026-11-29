package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.application.dto.AdminReleasePolicySummary;
import com.landy.admin.application.dto.AdminUpdateReleasePolicyCommand;
import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.fixture.AdminAppReleasePolicyFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminReleasePolicyReader;
import com.landy.admin.implementation.AdminReleasePolicyWriter;
import com.landy.admin.infra.persistence.AdminAppReleasePolicyRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("어드민 릴리즈 정책")
class AdminReleasePolicyServiceTest {

    @Mock
    private AdminAppReleasePolicyRepository releasePolicyRepository;

    private AdminReleasePolicyService adminReleasePolicyService;

    @org.junit.jupiter.api.BeforeEach
    void wireBusinessSteps() {
        adminReleasePolicyService = new AdminReleasePolicyService(
                new AdminReleasePolicyReader(releasePolicyRepository), new AdminReleasePolicyWriter());
    }

    @Test
    void updatesEditableFieldsAndKeepsIdentity() {
        AdminAppReleasePolicy policy = policy();
        given(releasePolicyRepository.findByAppReleasePolicyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(policy));

        AdminReleasePolicySummary summary = adminReleasePolicyService.updateReleasePolicy(1L, request(120, 100));

        assertThat(summary.latestBuildNumber()).isEqualTo(120);
        assertThat(summary.minSupportedBuildNumber()).isEqualTo(100);
        assertThat(summary.latestVersion()).isEqualTo("1.4.2");
        // 플랫폼·채널은 정책의 식별자라 바뀌지 않는다.
        assertThat(summary.platform()).isEqualTo(AdminAppPlatform.ANDROID);
        assertThat(summary.channel()).isEqualTo(AdminAppChannel.PRODUCTION);
        // 변경은 엔티티에 남아 호출 트랜잭션의 변경 감지가 커밋한다.
        assertThat(policy.getLatestBuildNumber()).isEqualTo(120);
    }

    @Test
    void trimsTextFieldsBeforeStoring() {
        AdminAppReleasePolicy policy = policy();
        given(releasePolicyRepository.findByAppReleasePolicyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(policy));

        AdminReleasePolicySummary summary = adminReleasePolicyService.updateReleasePolicy(
                1L,
                new AdminUpdateReleasePolicyCommand(
                        120, " 1.4.2 ", 100, " https://store ", " 강제 ", " 강제 문구 ", " 선택 ", " 선택 문구 "));

        assertThat(summary.latestVersion()).isEqualTo("1.4.2");
        assertThat(summary.storeUrl()).isEqualTo("https://store");
        assertThat(summary.forceUpdateTitle()).isEqualTo("강제");
        assertThat(summary.softUpdateMessage()).isEqualTo("선택 문구");
    }

    @Test
    void rejectsUnknownPolicy() {
        given(releasePolicyRepository.findByAppReleasePolicyIdAndDeletedAtIsNull(9L))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> adminReleasePolicyService.updateReleasePolicy(9L, request(120, 100)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.RELEASE_POLICY_NOT_FOUND);
    }

    @Test
    void rejectsMinSupportedBuildAboveLatestBuildWithoutChangingPolicy() {
        AdminAppReleasePolicy policy = policy();
        given(releasePolicyRepository.findByAppReleasePolicyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(policy));

        // 최신 버전 사용자까지 강제 업데이트에 걸려 앱을 못 쓰게 되는 조합이다.
        assertThatThrownBy(() -> adminReleasePolicyService.updateReleasePolicy(1L, request(100, 120)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.RELEASE_POLICY_INVALID);
        // 거절된 수정은 기존 값을 그대로 남긴다.
        assertThat(policy.getLatestBuildNumber()).isEqualTo(110);
        assertThat(policy.getMinSupportedBuildNumber()).isEqualTo(90);
    }

    @ParameterizedTest
    @CsvSource(
            value = {"NULL, 100, 1.4.2", "120, 0, 1.4.2", "120, 100, ' '"},
            nullValues = "NULL")
    void rejectsMissingOrNonPositiveBuildAndBlankText(Integer latestBuild, int minSupportedBuild, String version) {
        AdminAppReleasePolicy policy = policy();
        given(releasePolicyRepository.findByAppReleasePolicyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(policy));
        AdminUpdateReleasePolicyCommand command = new AdminUpdateReleasePolicyCommand(
                latestBuild, version, minSupportedBuild, "https://store", "강제", "강제 문구", "선택", "선택 문구");

        assertThatThrownBy(() -> adminReleasePolicyService.updateReleasePolicy(1L, command))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.RELEASE_POLICY_INVALID);
        assertThat(policy.getLatestVersion()).isEqualTo("1.4.1");
    }

    private AdminAppReleasePolicy policy() {
        return AdminAppReleasePolicyFixture.androidProduction(110, 90);
    }

    private AdminUpdateReleasePolicyCommand request(int latestBuild, int minSupportedBuild) {
        return new AdminUpdateReleasePolicyCommand(
                latestBuild,
                "1.4.2",
                minSupportedBuild,
                "https://play.google.com/store/apps/details?id=com.landy",
                "업데이트가 필요해요",
                "계속 사용하려면 업데이트해 주세요.",
                "새 버전이 나왔어요",
                "지금 업데이트할까요?");
    }
}
