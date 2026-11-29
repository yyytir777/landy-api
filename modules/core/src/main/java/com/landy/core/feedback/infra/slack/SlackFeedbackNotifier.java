package com.landy.core.feedback.infra.slack;

import static com.landy.core.global.config.RestClientConfig.SLACK_WEBHOOK;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import lombok.extern.slf4j.Slf4j;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;

@Slf4j
@Component
public class SlackFeedbackNotifier {

    private final String webhookUrl;
    private final RestClient restClient;

    public SlackFeedbackNotifier(
            @Value("${slack.feedback.webhook-url:}") String webhookUrl,
            @Qualifier(SLACK_WEBHOOK) RestClient restClient) {
        this.webhookUrl = webhookUrl;
        this.restClient = restClient;
    }

    /** 설정 누락은 이벤트가 처음 발생할 때가 아니라 기동 시점에 한 번 드러나야 한다. */
    @PostConstruct
    void warnIfWebhookMissing() {
        if (!StringUtils.hasText(webhookUrl)) {
            log.warn("slack.feedback.webhook-url이 비어 있어 피드백 Slack 알림이 발송되지 않습니다.");
        }
    }

    public void notify(FeedbackIntentSubmittedEvent event) {
        if (!StringUtils.hasText(webhookUrl)) {
            // 웹훅 설정 여부는 부팅 시 확정된다. 이벤트마다 알릴 값이 아니므로 진단용으로만 남긴다.
            log.debug("웹훅 URL이 비어있어 Slack 알림 발송을 생략합니다: userId={}", event.userId());
            return;
        }

        try {
            RestClient.RequestBodySpec webhookRequest =
                    restClient.post().uri(webhookUrl).contentType(MediaType.APPLICATION_JSON);
            SlackTextWebhookPayload webhookPayload = SlackTextWebhookPayload.from(event);
            webhookRequest.body(webhookPayload).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            log.warn(
                    "Slack 알림 발송을 실패했습니다: userId={}, status={}, body={}",
                    event.userId(),
                    e.getStatusCode().value(),
                    e.getResponseBodyAsString(),
                    e);
        } catch (RuntimeException e) {
            log.warn("Slack 알림 발송을 실패했습니다: userId={}", event.userId(), e);
        }
    }
}
