package com.landy.core.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDateTime;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.feedback.implementation.ContractRegistrationCancelFeedbackRecorder;
import com.landy.core.feedback.implementation.FeedbackIntentRecorder;
import com.landy.core.support.CoreJpaTest;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;
import com.landy.usecases.feedback.application.type.ExternalContractRegistrationCancelReason;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@CoreJpaTest
@Import({
    FeedbackService.class,
    FeedbackIntentRecorder.class,
    ContractRegistrationCancelFeedbackRecorder.class,
    UserReader.class
})
@Transactional
class ContractRegistrationCancelFeedbackIntegrationTest {

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Test
    void 무응답과_공백만_있는_의견은_행을_생성하지_않는다() {
        Long userId = createUser().getUserId();

        feedbackService.submitContractRegistrationCancel(
                userId, new ContractRegistrationCancelFeedbackCommand(null, null));
        feedbackService.submitContractRegistrationCancel(
                userId, new ContractRegistrationCancelFeedbackCommand(null, " \u00A0\n\u202F "));
        entityManager.flush();

        assertThat(countFeedback(userId)).isZero();
    }

    @Test
    void 한_사용자가_선택만_입력만_둘다인_의견을_각각_남길_수_있다() {
        Long userId = createUser().getUserId();
        Long otherUserId = createUser().getUserId();

        feedbackService.submitContractRegistrationCancel(
                userId,
                new ContractRegistrationCancelFeedbackCommand(ExternalContractRegistrationCancelReason.OTHER, null));
        feedbackService.submitContractRegistrationCancel(
                userId, new ContractRegistrationCancelFeedbackCommand(null, "\u00A0 필요한 자료를 찾는 중 \u202F"));
        feedbackService.submitContractRegistrationCancel(
                userId,
                new ContractRegistrationCancelFeedbackCommand(
                        ExternalContractRegistrationCancelReason.DIFFICULT_TO_USE, "입력 항목이 많아요"));
        entityManager.flush();
        entityManager.clear();

        assertThat(jdbcTemplate.queryForList(
                        "SELECT reason, reason_detail FROM contract_registration_cancel_feedbacks"
                                + " WHERE user_id = ? ORDER BY contract_registration_cancel_feedback_id",
                        userId))
                .extracting(row -> row.get("reason"), row -> row.get("reason_detail"))
                .containsExactly(
                        tuple("OTHER", null), tuple(null, "필요한 자료를 찾는 중"), tuple("DIFFICULT_TO_USE", "입력 항목이 많아요"));
        assertThat(countFeedback(otherUserId)).isZero();
    }

    @Test
    void 탈퇴한_계정은_새_취소_의견을_추가할_수_없다() {
        User user = createUser();
        Long userId = user.getUserId();
        user.markDeleted(LocalDateTime.now());
        userRepository.flush();
        entityManager.clear();

        assertThatThrownBy(() -> feedbackService.submitContractRegistrationCancel(
                        userId,
                        new ContractRegistrationCancelFeedbackCommand(
                                ExternalContractRegistrationCancelReason.REGISTER_LATER, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
        assertThat(countFeedback(userId)).isZero();
    }

    private User createUser() {
        return userRepository.save(User.builder()
                .provider(OAuthProvider.GOOGLE)
                .email(UUID.randomUUID() + "@example.com")
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private int countFeedback(Long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM contract_registration_cancel_feedbacks WHERE user_id = ?", Integer.class, userId);
    }
}
