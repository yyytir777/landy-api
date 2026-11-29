package com.landy.contractocr.infra.slack;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 재시도로 다시 검수를 기다리는 계약서의 Slack 검수 요청이 사용자 경로와 같은 설정 검사·문구를 쓰는지 확인한다. */
class SlackContractOcrReviewNotifierTest {

    private static final String WEBHOOK = "https://hooks.slack.com/services/contract-test";

    @Test
    @DisplayName("알림이 켜져 있는데 webhook이 비어 있으면 기동을 실패시킨다")
    void enabledWithoutWebhookFailsFast() {
        ContractOcrSlackWebhookClient client = new ContractOcrSlackWebhookClient(RestClient.create());

        assertThatThrownBy(() -> new SlackContractOcrReviewNotifier(true, "", "", client))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Slack 계약서 알림이 활성화되면 SLACK_CONTRACT_WEBHOOK_URL 설정이 필요합니다.");
    }

    @Test
    @DisplayName("관리자 주소가 있으면 검수 링크를, 없으면 검수 안내 문구를 붙인다")
    void sendsReviewRequestText() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo(WEBHOOK))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                                {"text":"새 계약서 검수 요청이 도착했습니다.\\ndocumentId: doc-1\\n원본 이미지: 2건\\n검수하기: https://admin.landy.example/contract-documents/doc-1"}
                                """, JsonCompareMode.STRICT))
                .andRespond(withSuccess());
        server.expect(requestTo(WEBHOOK))
                .andExpect(content().json("""
                                {"text":"새 계약서 검수 요청이 도착했습니다.\\ndocumentId: doc-2\\n원본 이미지: 1건\\n어드민의 계약서 관리 화면에서 검수해 주세요."}
                                """, JsonCompareMode.STRICT))
                .andRespond(withSuccess());
        ContractOcrSlackWebhookClient client = new ContractOcrSlackWebhookClient(restClientBuilder.build());

        new SlackContractOcrReviewNotifier(true, WEBHOOK, "https://admin.landy.example//", client)
                .notifySubmitted("doc-1", 2);
        new SlackContractOcrReviewNotifier(true, WEBHOOK, "", client).notifySubmitted("doc-2", 1);

        server.verify();
    }

    @Test
    @DisplayName("알림이 꺼져 있으면 webhook 없이도 기동하고 보내지 않는다")
    void disabledSendsNothing() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();

        new SlackContractOcrReviewNotifier(false, "", "", new ContractOcrSlackWebhookClient(restClientBuilder.build()))
                .notifySubmitted("doc-1", 1);

        server.verify();
    }
}
