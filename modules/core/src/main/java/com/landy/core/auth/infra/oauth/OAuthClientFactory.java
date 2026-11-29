package com.landy.core.auth.infra.oauth;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.landy.core.user.domain.type.OAuthProvider;

/** 공급자에 맞는 OAuth 클라이언트를 제공한다. 구체 구현체의 선택을 숨기며 등록된 빈을 재사용한다. */
@Component
public class OAuthClientFactory {

    private final Map<OAuthProvider, OAuthClient> clientsByProvider;

    public OAuthClientFactory(List<OAuthClient> clients) {
        Map<OAuthProvider, OAuthClient> registeredClients = new EnumMap<>(OAuthProvider.class);
        for (OAuthProvider provider : OAuthProvider.values()) {
            List<OAuthClient> supportedClients =
                    clients.stream().filter(client -> client.supports(provider)).toList();
            if (supportedClients.size() != 1) {
                throw new IllegalStateException("OAuth provider must have exactly one client: " + provider + " (found "
                        + supportedClients.size() + ")");
            }
            OAuthClient client = supportedClients.getFirst();
            registeredClients.put(provider, client);
        }
        this.clientsByProvider = Map.copyOf(registeredClients);
    }

    public OAuthClient getClient(OAuthProvider provider) {
        Objects.requireNonNull(provider, "provider");
        return clientsByProvider.get(provider);
    }
}
