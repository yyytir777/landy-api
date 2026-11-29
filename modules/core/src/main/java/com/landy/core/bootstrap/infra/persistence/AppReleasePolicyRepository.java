package com.landy.core.bootstrap.infra.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.core.bootstrap.domain.entity.AppReleasePolicy;
import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;

/** 앱 시작 API의 정책 조회 전용이다. 저장·수정 메서드를 노출하지 않는다. */
public interface AppReleasePolicyRepository extends Repository<AppReleasePolicy, Long> {

    Optional<AppReleasePolicy> findByPlatformAndChannelAndDeletedAtIsNull(AppPlatform platform, AppChannel channel);
}
