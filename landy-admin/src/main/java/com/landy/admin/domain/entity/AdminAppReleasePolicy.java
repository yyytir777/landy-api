package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 운영자가 수정하는 앱 배포 정책 행이다. 앱 시작 API는 같은 행의 읽기 전용 매핑으로 production 정책을 읽기만 하고,
 * 모든 채널의 목록 조회와 수정은 landy-admin이 소유한다.
 *
 * <p>공통 컬럼 정의는 core 매핑과 같게 두어 테스트 H2 스키마(create-drop)가 어느 매핑을 먼저 읽어도 같아지게 한다.
 */
@Entity(name = "AdminAppReleasePolicy")
@Table(name = "app_release_policies")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAppReleasePolicy extends AdminBaseEntity {

    // 관리자는 정책 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "app_release_policy_id")
    private Long appReleasePolicyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, insertable = false, updatable = false)
    private AdminAppPlatform platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, insertable = false, updatable = false)
    private AdminAppChannel channel;

    @Column(name = "latest_build_number", nullable = false)
    private Integer latestBuildNumber;

    @Column(name = "latest_version", nullable = false)
    private String latestVersion;

    @Column(name = "min_supported_build_number", nullable = false)
    private Integer minSupportedBuildNumber;

    @Column(name = "store_url", nullable = false)
    private String storeUrl;

    @Column(name = "force_update_title", nullable = false)
    private String forceUpdateTitle;

    @Column(name = "force_update_message", nullable = false)
    private String forceUpdateMessage;

    @Column(name = "soft_update_title", nullable = false)
    private String softUpdateTitle;

    @Column(name = "soft_update_message", nullable = false)
    private String softUpdateMessage;

    /**
     * 플랫폼·채널은 정책의 식별자라 바꾸지 않는다.
     *
     * <p>최소 지원 빌드가 최신 빌드를 넘으면 최신 버전을 쓰는 사용자까지 강제 업데이트에 걸려 앱을 못 쓰게 되므로
     * 저장 전에 막는다.
     */
    public void changeReleaseInfo(
            final Integer latestBuildNumber,
            final String latestVersion,
            final Integer minSupportedBuildNumber,
            final String storeUrl,
            final String forceUpdateTitle,
            final String forceUpdateMessage,
            final String softUpdateTitle,
            final String softUpdateMessage) {
        if (latestBuildNumber == null || minSupportedBuildNumber == null) {
            throw new IllegalArgumentException("빌드 번호는 필수입니다.");
        }
        if (latestBuildNumber < 1 || minSupportedBuildNumber < 1) {
            throw new IllegalArgumentException("빌드 번호는 1 이상이어야 합니다.");
        }
        if (minSupportedBuildNumber > latestBuildNumber) {
            throw new IllegalArgumentException("최소 지원 빌드 번호는 최신 빌드 번호보다 클 수 없습니다.");
        }
        this.latestBuildNumber = latestBuildNumber;
        this.latestVersion = requireText(latestVersion, "최신 버전");
        this.minSupportedBuildNumber = minSupportedBuildNumber;
        this.storeUrl = requireText(storeUrl, "스토어 URL");
        this.forceUpdateTitle = requireText(forceUpdateTitle, "강제 업데이트 제목");
        this.forceUpdateMessage = requireText(forceUpdateMessage, "강제 업데이트 문구");
        this.softUpdateTitle = requireText(softUpdateTitle, "선택 업데이트 제목");
        this.softUpdateMessage = requireText(softUpdateMessage, "선택 업데이트 문구");
    }

    private static String requireText(final String value, final String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + "은(는) 필수입니다.");
        }
        return value.trim();
    }
}
