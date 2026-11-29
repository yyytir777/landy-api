package com.landy.admin.infra.apple;

import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * Apple에 refresh 토큰 철회를 요청한다. 외부 호출이므로 트랜잭션 밖에서 부른다.
 *
 * <p>요청은 {@code POST https://appleid.apple.com/auth/revoke} form 본문({@code client_id}, {@code client_secret},
 * {@code token}, {@code token_type_hint=refresh_token})이다. 공급자 지연이 관리자 요청 스레드를 붙잡지 않도록 사용자 API의 Apple
 * 클라이언트와 같은 연결 3초·응답 5초 제한을 둔다. 다른 실행 모듈의 기본 HTTP 클라이언트 설정을 바꾸지 않도록 클라이언트를 빈으로
 * 등록하지 않고 여기서 직접 만든다.
 */
@Slf4j
@Component
public class AdminAppleTokenRevoker {

    private static final String APPLE_BASE_URL = "https://appleid.apple.com";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient restClient;
    private final AdminAppleProperties properties;
    private final AdminAppleClientSecretGenerator clientSecretGenerator;

    @Autowired
    public AdminAppleTokenRevoker(
            AdminAppleProperties properties,
            AdminAppleClientSecretGenerator clientSecretGenerator,
            ObjectProvider<ObservationRegistry> observationRegistry) {
        this(
                properties,
                clientSecretGenerator,
                APPLE_BASE_URL,
                observationRegistry.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    AdminAppleTokenRevoker(
            AdminAppleProperties properties,
            AdminAppleClientSecretGenerator clientSecretGenerator,
            String baseUrl,
            ObservationRegistry observationRegistry) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        // 다른 외부 호출과 같은 HTTP 클라이언트 지표(http.client.requests)를 남긴다.
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .observationRegistry(observationRegistry)
                .build();
        this.properties = properties;
        this.clientSecretGenerator = clientSecretGenerator;
    }

    /** 전송 실패와 4xx·5xx 응답은 원인을 경고로 남기고 APPLE_TOKEN_REVOCATION_FAILED로 바꾼다. */
    public void revoke(String refreshToken) {
        try {
            MultiValueMap<String, String> revokeRequest = revokeForm(refreshToken);
            restClient
                    .post()
                    .uri("/auth/revoke")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(revokeRequest)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Apple token 철회 실패", e);
            throw AdminException.of(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        }
    }

    private MultiValueMap<String, String> revokeForm(String refreshToken) {
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getClientId());
        String clientSecret = clientSecretGenerator.generate();
        form.add("client_secret", clientSecret);
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        return form;
    }
}
