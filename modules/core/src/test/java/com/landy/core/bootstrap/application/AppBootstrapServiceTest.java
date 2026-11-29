package com.landy.core.bootstrap.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;
import com.landy.core.bootstrap.implementation.AppReleasePolicyReader;
import com.landy.core.bootstrap.infra.persistence.AppReleasePolicyRepository;
import com.landy.core.fixture.AppReleasePolicyFixture;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

@ExtendWith(MockitoExtension.class)
class AppBootstrapServiceTest {

    @Mock
    private AppReleasePolicyRepository appReleasePolicyRepository;

    private AppBootstrapService service;

    @BeforeEach
    void setUp() {
        service = new AppBootstrapService(new AppReleasePolicyReader(appReleasePolicyRepository));
    }

    private AppBootstrapCommand request(int buildNumber) {
        return new AppBootstrapCommand("android", "1.0.0", buildNumber, "14");
    }

    private void givenAndroidProductionPolicy() {
        given(appReleasePolicyRepository.findByPlatformAndChannelAndDeletedAtIsNull(
                        AppPlatform.ANDROID, AppChannel.PRODUCTION))
                .willReturn(Optional.of(AppReleasePolicyFixture.builder()
                        .latestBuildNumber(15)
                        .minSupportedBuildNumber(13)
                        .build()));
    }

    @ParameterizedTest
    @CsvSource({
        "2,  force, MIN_VERSION_NOT_MET, https://play.google.com/store/apps/details?id=com.landy.app",
        "14, soft,  UPDATE_AVAILABLE,    https://play.google.com/store/apps/details?id=com.landy.app",
        "15, none,  ,"
    })
    void resolvesUpdateTypeAndReasonContract(int buildNumber, String type, String reason, String storeUrl) {
        givenAndroidProductionPolicy();

        AppBootstrapResponse.AppUpdate update =
                service.bootstrap(request(buildNumber)).appUpdate();

        assertThat(update.type()).isEqualTo(type);
        assertThat(update.reason()).isEqualTo(reason);
        assertThat(update.storeUrl()).isEqualTo(storeUrl);
    }

    @Test
    void returnsNoneWhenPolicyMissing() {
        given(appReleasePolicyRepository.findByPlatformAndChannelAndDeletedAtIsNull(
                        AppPlatform.ANDROID, AppChannel.PRODUCTION))
                .willReturn(Optional.empty());

        AppBootstrapResponse response = service.bootstrap(request(2));

        assertThat(response.appUpdate().type()).isEqualTo("none");
    }

    @Test
    void returnsNoneForUnknownPlatform() {
        AppBootstrapResponse response = service.bootstrap(new AppBootstrapCommand("windows", "1.0.0", 2, "14"));

        assertThat(response.appUpdate().type()).isEqualTo("none");
    }
}
