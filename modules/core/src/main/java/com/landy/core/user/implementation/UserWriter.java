package com.landy.core.user.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;

/** 호출자가 연 트랜잭션 안에서 사용자 상태 변경을 적용한다. */
@Component
@RequiredArgsConstructor
public class UserWriter {

    private final Clock clock;

    /**
     * 조회·권한 확인이 끝난 사용자의 온보딩 완료 상태를 반영한다.
     */
    public void completeOnboarding(User user) {
        user.completeOnboarding();
    }

    /**
     * 하위 도메인 정리가 끝난 계정에 삭제 시각을 기록해 새 접근을 차단한다.
     */
    public void markDeleted(User user) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        user.markDeleted(deletedAt);
    }

    /** 삭제된 계정에도 남길 선택 의견을 삭제 시각과 같은 트랜잭션에 기록한다. */
    public void markDeleted(User user, UserWithdrawalFeedback feedback) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        user.recordWithdrawalFeedback(feedback.reason(), feedback.reasonDetail());
        user.markDeleted(deletedAt);
    }
}
