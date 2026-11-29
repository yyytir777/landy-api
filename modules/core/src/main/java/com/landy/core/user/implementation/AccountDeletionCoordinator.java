package com.landy.core.user.implementation;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;

@Component
public class AccountDeletionCoordinator {

    private final List<UserDataLifecycle> userDataLifecycles;
    private final UserWriter userWriter;

    public AccountDeletionCoordinator(List<UserDataLifecycle> userDataLifecycles, UserWriter userWriter) {
        Set<String> lifecycleContexts = new HashSet<>();
        for (UserDataLifecycle userDataLifecycle : userDataLifecycles) {
            if (!lifecycleContexts.add(userDataLifecycle.context())) {
                throw new IllegalStateException("중복된 회원 탈퇴 lifecycle context: " + userDataLifecycle.context());
            }
        }
        this.userDataLifecycles = List.copyOf(userDataLifecycles);
        this.userWriter = userWriter;
    }

    /** 호출자 트랜잭션 참여를 강제한다. 트랜잭션 밖 호출은 lifecycle별 autocommit으로 부분 삭제가 확정되므로 즉시 실패시킨다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(User user) {
        deleteOwnedData(user);
        userWriter.markDeleted(user);
    }

    /** 하위 context 정리가 성공한 뒤 의견과 계정 삭제를 함께 기록한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(User user, UserWithdrawalFeedback feedback) {
        deleteOwnedData(user);
        userWriter.markDeleted(user, feedback);
    }

    private void deleteOwnedData(User user) {
        for (UserDataLifecycle userDataLifecycle : userDataLifecycles) {
            userDataLifecycle.deleteForUser(user.getUserId());
        }
    }
}
