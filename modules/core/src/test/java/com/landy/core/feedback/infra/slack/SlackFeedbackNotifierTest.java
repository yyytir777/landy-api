package com.landy.core.feedback.infra.slack;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;

class SlackFeedbackNotifierTest {

    private static final String WEBHOOK_URL = "https://hooks.slack.com/services/test";

    @Test
    void notifyPostsFeedbackIntentPayloadToConfiguredWebhook() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackFeedbackNotifier notifier = new SlackFeedbackNotifier(WEBHOOK_URL, restClientBuilder.build());
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(method(POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(containsString("\"text\"")))
                .andExpect(content().string(containsString("카카오 채널에 진입했습니다.")))
                .andExpect(content().string(containsString("userId: 1")))
                .andExpect(content().string(containsString("entryPoint: account")))
                .andRespond(withSuccess());

        notifier.notify(event());

        server.verify();
    }

    @Test
    void notifyMarksMissingEntryPointAsUnknown() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackFeedbackNotifier notifier = new SlackFeedbackNotifier(WEBHOOK_URL, restClientBuilder.build());
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(content().string(containsString("entryPoint: unknown")))
                .andRespond(withSuccess());

        notifier.notify(new FeedbackIntentSubmittedEvent(1L, null, OCCURRED_AT));

        server.verify();
    }

    @Test
    void notifySkipsWhenWebhookUrlIsEmpty() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackFeedbackNotifier notifier = new SlackFeedbackNotifier("", restClientBuilder.build());
        server.expect(never(), requestTo(WEBHOOK_URL));

        notifier.notify(event());

        server.verify();
    }

    @Test
    void notifyDoesNotPropagateFailedSlackResponse() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(restClientBuilder).build();
        SlackFeedbackNotifier notifier = new SlackFeedbackNotifier(WEBHOOK_URL, restClientBuilder.build());
        server.expect(requestTo(WEBHOOK_URL)).andRespond(withServerError().body("invalid_payload"));

        assertThatCode(() -> notifier.notify(event())).doesNotThrowAnyException();

        server.verify();
    }

    @Test
    void notifyDoesNotPropagateHttpFailure() {
        ClientHttpRequestFactory requestFactory = (uri, httpMethod) -> {
            throw new IllegalStateException("slack down");
        };
        RestClient restClient =
                RestClient.builder().requestFactory(requestFactory).build();
        SlackFeedbackNotifier notifier = new SlackFeedbackNotifier(WEBHOOK_URL, restClient);

        assertThatCode(() -> notifier.notify(event())).doesNotThrowAnyException();
    }

    private static final LocalDateTime OCCURRED_AT = LocalDateTime.of(2026, 6, 6, 20, 30);

    private FeedbackIntentSubmittedEvent event() {
        return new FeedbackIntentSubmittedEvent(1L, "account", OCCURRED_AT);
    }
}
