package com.landy.core.feedback.infra.slack;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;

public record SlackTextWebhookPayload(String text) {

    public static SlackTextWebhookPayload from(FeedbackIntentSubmittedEvent event) {
        return new SlackTextWebhookPayload(
                """
            유저가 문의/피드백 카카오 채널에 진입했습니다.
            userId: %d
            entryPoint: %s
            occurredAt: %s
            """.formatted(
                        event.userId(), event.entryPoint() == null ? "unknown" : event.entryPoint(), event.occurredAt()).strip());
    }
}
