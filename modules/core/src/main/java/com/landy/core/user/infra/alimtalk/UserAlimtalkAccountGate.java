package com.landy.core.user.infra.alimtalk;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.send.AlimtalkAccountGate;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;

/** 계정 단위 알림톡 차단 스위치를 rental에 알려 주는 어댑터다. */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class UserAlimtalkAccountGate implements AlimtalkAccountGate {

    private final UserRepository userRepository;

    @Override
    public boolean isSendingAllowed(Long userId) {
        return userRepository
                .findByUserIdAndDeletedAtIsNull(userId)
                .map(User::isAlimtalkEnabled)
                .orElse(false);
    }
}
