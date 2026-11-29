package com.landy.core.bootstrap.implementation;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.bootstrap.domain.entity.AppReleasePolicy;
import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;
import com.landy.core.bootstrap.domain.type.AppUpdateType;
import com.landy.core.bootstrap.infra.persistence.AppReleasePolicyRepository;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AppReleasePolicyReader {

    /** MVP는 채널을 받지 않고 production 정책만 조회한다. 채널 분리는 Future Plan. */
    private static final AppChannel MVP_CHANNEL = AppChannel.PRODUCTION;

    private final AppReleasePolicyRepository appReleasePolicyRepository;

    /**
     * 플랫폼의 production 정책과 앱 빌드를 비교해 업데이트 수준을 결정한다. 빌드·플랫폼·정책을 확인할 수 없으면 업데이트 없음으로 응답한다.
     */
    public AppBootstrapResponse bootstrap(AppBootstrapCommand command) {
        if (command.buildNumber() == null) {
            return AppBootstrapResponse.none();
        }
        Optional<AppReleasePolicy> releasePolicy = AppPlatform.from(command.platform())
                .flatMap(platform ->
                        appReleasePolicyRepository.findByPlatformAndChannelAndDeletedAtIsNull(platform, MVP_CHANNEL));
        return releasePolicy
                .map(policy -> {
                    AppUpdateType updateType = policy.resolveUpdateType(command.buildNumber());
                    return AppBootstrapResponseMapper.toBootstrapResponse(policy, updateType);
                })
                .orElseGet(AppBootstrapResponse::none);
    }
}
