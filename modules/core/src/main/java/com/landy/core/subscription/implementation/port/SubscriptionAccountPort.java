package com.landy.core.subscription.implementation.port;

import java.util.Optional;
import java.util.UUID;

/** 계정 활성 여부와 user-first 잠금만 받아 구독과 가입 업무 사이의 순환 의존을 막는다. */
public interface SubscriptionAccountPort {

    Account requireActive(Long userId);

    Account lockActive(Long userId);

    Optional<Account> findByUuidIncludingDeleted(UUID userUuid);

    Optional<Account> lockIncludingDeleted(Long userId);

    /**
     * {@code reviewAccount}는 심사·QA용 예약 대역 번호로 가입한 계정이다. 실제로 발급되지 않는 번호라 심사자와 팀만 쓰며,
     * 운영에서도 그 계정의 실제 스토어 Sandbox 거래를 혜택 근거로 인정한다.
     */
    record Account(Long userId, UUID userUuid, boolean active, boolean reviewAccount) {}
}
