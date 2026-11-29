package com.landy.apis.feedback.presentation.dto;

import jakarta.validation.constraints.Size;

import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;

public record FeedbackIntentRequest(@Size(max = 50) String entryPoint) {

    public FeedbackIntentCommand toCommand() {
        return new FeedbackIntentCommand(entryPoint);
    }
}
