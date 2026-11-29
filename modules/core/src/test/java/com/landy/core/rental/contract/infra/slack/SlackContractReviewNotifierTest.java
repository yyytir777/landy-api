package com.landy.core.rental.contract.infra.slack;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SlackContractReviewNotifierTest {

    private static final String WEBHOOK_URL = "https://hooks.slack.com/services/contract-test";
    private static final String DOCUMENT_ID = "6f7c2f66-6a2b-4b59-9b64-2b8f3a1d9c01";

    @Test
    @DisplayName("검수 요청 알림에 문서 ID·원본 수·관리자 링크를 싣는다")
    void notifySubmittedPostsReviewRequestWithDocumentAndReviewLink() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackContractReviewNotifier notifier = new SlackContractReviewNotifier(
                true, WEBHOOK_URL, "https://admin.landy.example/", restClientBuilder.build());
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(method(POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(containsString(DOCUMENT_ID)))
                .andExpect(content().string(containsString("원본 이미지: 2건")))
                .andExpect(content()
                        .string(containsString("https://admin.landy.example/contract-documents/" + DOCUMENT_ID)))
                .andRespond(withSuccess());

        notifier.notifySubmitted(DOCUMENT_ID, 2);

        server.verify();
    }

    @Test
    @DisplayName("Slack 발송 실패는 삼키지 않고 호출자에게 던져 실패를 기록하게 한다")
    void notifySubmittedPropagatesFailureToCaller() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackContractReviewNotifier notifier =
                new SlackContractReviewNotifier(true, WEBHOOK_URL, "", restClientBuilder.build());
        server.expect(requestTo(WEBHOOK_URL)).andRespond(withServerError());

        assertThatThrownBy(() -> notifier.notifySubmitted(DOCUMENT_ID, 2)).isInstanceOf(RuntimeException.class);

        server.verify();
    }

    @Test
    @DisplayName("webhook URL이 비어 있으면 기동 시점에 실패한다")
    void constructorFailsFastWithoutWebhookUrl() {
        assertThatThrownBy(() -> new SlackContractReviewNotifier(
                        true, "", "", RestClient.builder().build()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Slack 알림이 비활성화되면 webhook 호출 없이 검수 요청 알림을 끝낸다")
    void disabledSkipsReviewRequestWithoutWebhookUrl() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackContractReviewNotifier notifier =
                new SlackContractReviewNotifier(false, "", "", restClientBuilder.build());

        notifier.notifySubmitted(DOCUMENT_ID, 2);

        server.verify();
    }
}
