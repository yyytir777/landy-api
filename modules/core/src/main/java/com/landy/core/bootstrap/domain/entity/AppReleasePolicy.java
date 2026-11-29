package com.landy.core.bootstrap.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;
import com.landy.core.bootstrap.domain.type.AppUpdateType;
import com.landy.core.global.entity.BaseEntity;

/**
 * 앱 시작 API가 읽는 배포 정책이다. 사용자 경로는 production 정책을 읽기만 하므로 변경 규칙을 두지 않는다.
 * 운영자의 정책 수정은 landy-admin이 같은 테이블의 자체 매핑으로 처리한다.
 */
@Entity
@Table(name = "app_release_policies")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AppReleasePolicy extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "app_release_policy_id")
    private Long appReleasePolicyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false)
    private AppPlatform platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false)
    private AppChannel channel;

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

    @Builder
    private AppReleasePolicy(
            final AppPlatform platform,
            final AppChannel channel,
            final Integer latestBuildNumber,
            final String latestVersion,
            final Integer minSupportedBuildNumber,
            final String storeUrl,
            final String forceUpdateTitle,
            final String forceUpdateMessage,
            final String softUpdateTitle,
            final String softUpdateMessage) {
        this.platform = platform;
        this.channel = channel;
        this.latestBuildNumber = latestBuildNumber;
        this.latestVersion = latestVersion;
        this.minSupportedBuildNumber = minSupportedBuildNumber;
        this.storeUrl = storeUrl;
        this.forceUpdateTitle = forceUpdateTitle;
        this.forceUpdateMessage = forceUpdateMessage;
        this.softUpdateTitle = softUpdateTitle;
        this.softUpdateMessage = softUpdateMessage;
    }

    public AppUpdateType resolveUpdateType(final int currentBuildNumber) {
        if (currentBuildNumber < minSupportedBuildNumber) {
            return AppUpdateType.FORCE;
        }
        if (currentBuildNumber < latestBuildNumber) {
            return AppUpdateType.SOFT;
        }
        return AppUpdateType.NONE;
    }
}
