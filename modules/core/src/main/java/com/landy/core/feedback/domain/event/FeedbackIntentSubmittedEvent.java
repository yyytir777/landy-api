package com.landy.core.feedback.domain.event;

import java.time.LocalDateTime;

public record FeedbackIntentSubmittedEvent(Long userId, String entryPoint, LocalDateTime occurredAt) {}
