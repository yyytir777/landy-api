package com.landy.core.auth.infra.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.infra.apple.AppleJwkCache;
import com.landy.core.auth.infra.apple.AppleProperties;
import com.landy.core.user.domain.type.OAuthProvider;

class OAuthClientFactoryTest {

    private final GoogleOauthClient googleOauthClient =
            new GoogleOauthClient(mock(GoogleApi.class), List.of("client-id"));
    private final KakaoOauthClient kakaoOauthClient = new KakaoOauthClient(mock(KakaoApi.class));
    private final AppleOauthClient appleOauthClient =
            new AppleOauthClient(mock(AppleJwkCache.class), mock(AppleProperties.class), Clock.systemUTC());
    private final List<OAuthClient> clients = List.of(googleOauthClient, kakaoOauthClient, appleOauthClient);

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void returnsRegisteredClientRegardlessOfInjectionOrder(OAuthProvider provider) {
        List<OAuthClient> reversedClients = new ArrayList<>(clients);
        Collections.reverse(reversedClients);
        OAuthClientFactory factory = new OAuthClientFactory(reversedClients);
        OAuthClient expectedClient = switch (provider) {
            case GOOGLE -> googleOauthClient;
            case KAKAO -> kakaoOauthClient;
            case APPLE -> appleOauthClient;
        };

        OAuthClient client = factory.getClient(provider);

        assertThat(client).isSameAs(expectedClient);
    }

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void rejectsMissingProviderDuringConstruction(OAuthProvider provider) {
        List<OAuthClient> incompleteClients =
                clients.stream().filter(client -> !client.supports(provider)).toList();

        assertThatThrownBy(() -> new OAuthClientFactory(incompleteClients))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(provider.name())
                .hasMessageContaining("found 0");
    }

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void rejectsDuplicateSupportInsteadOfSelectingTheFirstClient(OAuthProvider provider) {
        List<OAuthClient> duplicateClients = new ArrayList<>(clients);
        duplicateClients.add(new TestOAuthClient(provider));

        assertThatThrownBy(() -> new OAuthClientFactory(duplicateClients))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(provider.name())
                .hasMessageContaining("found 2");
    }

    private record TestOAuthClient(OAuthProvider supportedProvider) implements OAuthClient {

        @Override
        public boolean supports(OAuthProvider provider) {
            return provider == supportedProvider;
        }

        @Override
        public OAuthUserInfo fetchUserInfo(String token) {
            throw new AssertionError("Selecting a client must not authenticate with an external provider");
        }
    }
}
