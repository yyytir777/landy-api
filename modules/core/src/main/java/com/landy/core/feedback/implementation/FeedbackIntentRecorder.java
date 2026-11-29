package com.landy.core.feedback.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;
import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;

/** 피드백 진입 의도를 현재 시각과 함께 이벤트로 기록한다. */
@Component
@RequiredArgsConstructor
public class FeedbackIntentRecorder {

    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    /**
     * 피드백 진입 사용자·위치·현재 시각을 이벤트로 발행해 후속 전달 작업의 입력을 남긴다.
     */
    public void record(Long userId, FeedbackIntentCommand command) {
        FeedbackIntentSubmittedEvent submittedEvent =
                new FeedbackIntentSubmittedEvent(userId, command.entryPoint(), LocalDateTime.now(clock));
        eventPublisher.publishEvent(submittedEvent);
    }
}
