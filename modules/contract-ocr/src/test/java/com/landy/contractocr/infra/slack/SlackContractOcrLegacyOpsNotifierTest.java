package com.landy.contractocr.infra.slack;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SlackContractOcrLegacyOpsNotifierTest {

    private static final String WEBHOOK = "https://hooks.slack.com/services/contract-test";

    @Test
    @DisplayName("Slack 알림이 비활성화되면 운영 경고를 발송하지 않는다")
    void disabledSkipsOpsNotification() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackContractOcrLegacyOpsNotifier notifier = new SlackContractOcrLegacyOpsNotifier(
                false,
                WEBHOOK,
                "https://admin.landy.example",
                new ContractOcrSlackWebhookClient(restClientBuilder.build()));

        notifier.notifyAutoRegisterFallback("document-id", "자동 등록 실패");

        server.verify();
    }

    @Test
    @DisplayName("자동 등록 거절 경고에는 사유와 관리자 검수 링크를 담은 text 본문만 보낸다")
    void sendsFallbackWithAdminLink() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo(WEBHOOK))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                                {"text":"⚠️ 계약서 자동 등록 실패 — 어드민 재확인이 필요합니다.\\ndocumentId: document-id\\n사유: CONTRACT_OCR_DRAFT_INVALID\\n확인하기: https://admin.landy.example/contract-documents/document-id"}
                                """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess());
        SlackContractOcrLegacyOpsNotifier notifier = new SlackContractOcrLegacyOpsNotifier(
                true,
                WEBHOOK,
                "https://admin.landy.example/",
                new ContractOcrSlackWebhookClient(restClientBuilder.build()));

        notifier.notifyAutoRegisterFallback("document-id", "CONTRACT_OCR_DRAFT_INVALID");

        server.verify();
    }

    @Test
    @DisplayName("webhook이 없거나 발송이 실패해도 운영 경고는 예외를 던지지 않는다")
    void missingWebhookOrFailureIsBestEffort() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo(WEBHOOK)).andRespond(withServerError());
        ContractOcrSlackWebhookClient client = new ContractOcrSlackWebhookClient(restClientBuilder.build());

        Assertions.assertThatCode(() -> new SlackContractOcrLegacyOpsNotifier(true, "", "", client)
                        .notifyAutoRegisterFallback("document-id", "CODE"))
                .doesNotThrowAnyException();
        Assertions.assertThatCode(() -> new SlackContractOcrLegacyOpsNotifier(true, WEBHOOK, "", client)
                        .notifyAutoRegisterFallback("document-id", "CODE"))
                .doesNotThrowAnyException();
        server.verify();
    }
}
