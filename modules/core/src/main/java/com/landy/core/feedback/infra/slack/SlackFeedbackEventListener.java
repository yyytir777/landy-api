package com.landy.core.feedback.infra.slack;

import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;

@Slf4j
@Component
@RequiredArgsConstructor
public class SlackFeedbackEventListener {

    private final SlackFeedbackNotifier slackFeedbackNotifier;

    @Async
    @EventListener
    public void handle(FeedbackIntentSubmittedEvent event) {
        slackFeedbackNotifier.notify(event);
    }
}
