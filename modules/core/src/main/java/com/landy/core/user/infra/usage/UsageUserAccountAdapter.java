package com.landy.core.user.infra.usage;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.implementation.ReviewPhonePolicy;
import com.landy.core.usage.implementation.port.UsageAccountPort;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;

/** 탈퇴해도 계정 행에 남는 인증 번호로 같은 사람의 이전 계정을 찾는다. 사용량에 번호를 복제하지 않는다. */
@Component
@RequiredArgsConstructor
public class UsageUserAccountAdapter implements UsageAccountPort {

    /**
     * 개인정보처리방침에 밝힌 탈퇴 계정 전화번호의 보유 기간이다. 파기는 운영자가 확인 후 수동으로 한다
     * (docs/ACCOUNT_DELETION.md). 파기가 늦어져도 기간이 지난 번호는 이어받기 판정에 쓰지 않는다.
     */
    static final Period WITHDRAWN_PHONE_RETENTION = Period.ofYears(2);

    private final UserReader userReader;
    private final UserRepository userRepository;
    private final Clock clock;

    @Override
    public List<Long> findWithdrawnAccountsWithSamePhone(Long userId) {
        String phone = userReader.getActive(userId).getPhone();
        // 심사·QA용 예약 대역은 여러 계정이 함께 쓰므로 같은 사람의 이전 계정으로 보지 않는다.
        if (phone == null || ReviewPhonePolicy.isReservedNumber(phone)) return List.of();
        LocalDateTime withdrawnSince = LocalDateTime.now(clock).minus(WITHDRAWN_PHONE_RETENTION);
        return userRepository.findWithdrawnUserIdsByPhone(phone, userId, withdrawnSince);
    }
}
