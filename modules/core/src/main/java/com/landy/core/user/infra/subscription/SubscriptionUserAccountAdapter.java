package com.landy.core.user.infra.subscription;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.implementation.ReviewPhonePolicy;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;

/** 구독에 계정 데이터를 복제하지 않고 사용자 경로의 활성 조건·행 잠금을 제공한다. */
@Component
@RequiredArgsConstructor
public class SubscriptionUserAccountAdapter implements SubscriptionAccountPort {

    private final UserReader userReader;
    private final UserRepository userRepository;

    @Override
    public Account requireActive(Long userId) {
        return toAccount(userReader.getActive(userId));
    }

    @Override
    public Account lockActive(Long userId) {
        return toAccount(userReader.getActiveForUpdate(userId));
    }

    @Override
    public Optional<Account> findByUuidIncludingDeleted(UUID userUuid) {
        return userRepository.findByUserUuid(userUuid).map(SubscriptionUserAccountAdapter::toAccount);
    }

    @Override
    public Optional<Account> lockIncludingDeleted(Long userId) {
        return userRepository.findByUserIdForUpdate(userId).map(SubscriptionUserAccountAdapter::toAccount);
    }

    /** 심사 계정은 App Store 심사마다 새로 만들어져 UUID를 미리 등록할 수 없으므로 번호 대역으로 판정한다. */
    private static Account toAccount(User user) {
        return new Account(
                user.getUserId(),
                user.getUserUuid(),
                !user.isDeleted(),
                ReviewPhonePolicy.isReservedNumber(user.getPhone()));
    }
}
