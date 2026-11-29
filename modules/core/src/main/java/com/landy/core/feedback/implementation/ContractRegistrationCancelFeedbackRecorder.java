package com.landy.core.feedback.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.feedback.domain.entity.ContractRegistrationCancelFeedback;
import com.landy.core.feedback.domain.type.ContractRegistrationCancelReason;
import com.landy.core.feedback.infra.persistence.ContractRegistrationCancelFeedbackRepository;
import com.landy.core.global.domain.vo.FeedbackDetail;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.UserReader;
import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;

/** 취소 의견을 검증하고, 탈퇴와 같은 사용자 잠금 아래 제출한 응답만 저장한다. */
@Component
@RequiredArgsConstructor
public class ContractRegistrationCancelFeedbackRecorder {

    private final ContractRegistrationCancelFeedbackRepository contractRegistrationCancelFeedbackRepository;
    private final UserReader userReader;

    public void record(Long userId, ContractRegistrationCancelFeedbackCommand command) {
        FeedbackDetail reasonDetail = FeedbackDetail.of(command.reasonDetail());
        ContractRegistrationCancelReason reason =
                ContractRegistrationCancelFeedbackContractMapper.toReason(command.reason());
        if (reason == null && reasonDetail.value() == null) {
            return;
        }
        User user = userReader.getActiveForUpdate(userId);
        ContractRegistrationCancelFeedback feedback =
                ContractRegistrationCancelFeedback.of(user.getUserId(), reason, reasonDetail);
        contractRegistrationCancelFeedbackRepository.save(feedback);
    }
}
