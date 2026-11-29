package com.landy.apis.feedback.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.feedback.presentation.dto.ContractRegistrationCancelFeedbackRequest;
import com.landy.apis.feedback.presentation.dto.FeedbackIntentRequest;
import com.landy.usecases.feedback.application.FeedbackUseCase;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/feedbacks")
public class FeedbackController {

    private final FeedbackUseCase feedbackUseCase;

    @PostMapping("/intents")
    public ResponseEntity<Void> notifyFeedbackIntent(
            @Auth Long userId, @Valid @RequestBody FeedbackIntentRequest request) {
        feedbackUseCase.notifyFeedbackIntent(userId, request.toCommand());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/contract-registration-cancellations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> submitContractRegistrationCancel(
            @Auth Long userId, @Valid @RequestBody ContractRegistrationCancelFeedbackRequest request) {
        feedbackUseCase.submitContractRegistrationCancel(userId, request.toCommand());
        return ResponseEntity.noContent().build();
    }
}
