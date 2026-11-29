package com.landy.core.usage.implementation.port;

import java.util.List;

/** 사용량이 가입 업무에 의존하지 않고, 같은 번호로 다시 가입한 계정의 이전 계정만 알게 한다. */
public interface UsageAccountPort {

    /**
     * 활성 계정과 같은 인증 번호를 쓰던 탈퇴 계정을 최근 탈퇴 순으로 반환한다.
     *
     * <p>심사용 공용 번호는 여러 계정이 함께 쓰므로 이어받을 이전 계정으로 보지 않는다.
     */
    List<Long> findWithdrawnAccountsWithSamePhone(Long userId);
}
