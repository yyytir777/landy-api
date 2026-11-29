package com.landy.usecases.feedback.application;

import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;
import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;

/** 채널 진입 의도와 사용자가 제출한 계약 등록 취소 의견을 접수하는 공개 계약이다. */
public interface FeedbackUseCase {

    /**
     * 사용자의 피드백 진입 위치를 이벤트 기록 작업에 전달한다.
     */
    void notifyFeedbackIntent(Long userId, FeedbackIntentCommand command);

    /** 실제 제출한 계약 등록 취소 의견을 기록한다. 두 입력이 모두 비면 아무 행도 만들지 않는다. */
    void submitContractRegistrationCancel(Long userId, ContractRegistrationCancelFeedbackCommand command);
}
