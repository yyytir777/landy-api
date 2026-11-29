package com.landy.usecases.feedback.application.dto;

/** HTTP 요청 형태와 독립적인 FeedbackIntent 업무 입력이다. */
public record FeedbackIntentCommand(String entryPoint) {}
