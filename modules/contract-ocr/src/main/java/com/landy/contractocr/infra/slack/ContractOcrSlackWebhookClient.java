package com.landy.contractocr.infra.slack;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 계약서 검수 채널 Slack webhook으로 문구를 POST한다.
 *
 * <p>같은 JVM의 다른 모듈이 {@code RestClient}를 타입·이름으로 주입받으므로 빈으로 노출하지 않고 이 클래스 안에서 만든다.
 * 연결·응답 timeout은 사용자 경로의 Slack webhook client와 같은 3초다. 실패는 호출자가 처리한다.
 */
@Component
public class ContractOcrSlackWebhookClient {

    private static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    private final RestClient restClient;

    @Autowired
    public ContractOcrSlackWebhookClient() {
        this(defaultRestClient());
    }

    /** 테스트가 요청을 검증할 client를 넣는다. */
    ContractOcrSlackWebhookClient(RestClient restClient) {
        this.restClient = restClient;
    }

    public void post(String webhookUrl, String text) {
        restClient
                .post()
                .uri(webhookUrl)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ContractOcrSlackPayload(text))
                .retrieve()
                .toBodilessEntity();
    }

    private static RestClient defaultRestClient() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECTION_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
