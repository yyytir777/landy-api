package com.landy.core.feedback.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.feedback.domain.type.ContractRegistrationCancelReason;
import com.landy.core.global.domain.vo.FeedbackDetail;
import com.landy.core.global.entity.BaseEntity;

/** 사용자가 제출한 등록 취소 의견이다. 삭제 표시된 행도 원문과 함께 영구 보관한다. */
@Entity
@Table(name = "contract_registration_cancel_feedbacks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractRegistrationCancelFeedback extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_registration_cancel_feedback_id")
    private Long contractRegistrationCancelFeedbackId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 64)
    private ContractRegistrationCancelReason reason;

    @Column(name = "reason_detail", length = 500)
    private String reasonDetail;

    private ContractRegistrationCancelFeedback(
            Long userId, ContractRegistrationCancelReason reason, FeedbackDetail reasonDetail) {
        this.userId = userId;
        this.reason = reason;
        this.reasonDetail = reasonDetail.value();
    }

    public static ContractRegistrationCancelFeedback of(
            Long userId, ContractRegistrationCancelReason reason, FeedbackDetail reasonDetail) {
        return new ContractRegistrationCancelFeedback(userId, reason, reasonDetail);
    }
}
