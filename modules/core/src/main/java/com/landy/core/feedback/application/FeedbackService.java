package com.landy.core.feedback.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.feedback.implementation.ContractRegistrationCancelFeedbackRecorder;
import com.landy.core.feedback.implementation.FeedbackIntentRecorder;
import com.landy.usecases.feedback.application.FeedbackUseCase;
import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;
import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;

/** 채널 진입 의도와 계약 등록 취소 의견의 기록 단계를 조립한다. */
@Service
@RequiredArgsConstructor
public class FeedbackService implements FeedbackUseCase {

    private final FeedbackIntentRecorder feedbackIntentRecorder;
    private final ContractRegistrationCancelFeedbackRecorder contractRegistrationCancelFeedbackRecorder;

    @Override
    public void notifyFeedbackIntent(Long userId, FeedbackIntentCommand command) {
        feedbackIntentRecorder.record(userId, command);
    }

    @Transactional
    @Override
    public void submitContractRegistrationCancel(Long userId, ContractRegistrationCancelFeedbackCommand command) {
        contractRegistrationCancelFeedbackRecorder.record(userId, command);
    }
}
