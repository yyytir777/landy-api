package com.landy.core.user.infra.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;

/** 심사·QA용 예약 대역은 여러 계정이 함께 쓰므로 탈퇴 계정의 무료 횟수를 이어받는 대상으로 보지 않는다. */
class UsageUserAccountAdapterTest {

    private final UserReader userReader = mock(UserReader.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private static final Instant NOW = Instant.parse("2026-11-06T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final UsageUserAccountAdapter adapter =
            new UsageUserAccountAdapter(userReader, userRepository, Clock.fixed(NOW, SEOUL));

    @ParameterizedTest
    @ValueSource(strings = {"010-0000-0000", "010-0000-1234"})
    void reservedReviewNumbersDoNotContinueAnotherAccountsCredits(String reservedPhone) {
        given(userReader.getActive(1L)).willReturn(user(reservedPhone));

        assertThat(adapter.findWithdrawnAccountsWithSamePhone(1L)).isEmpty();
        verify(userRepository, never()).findWithdrawnUserIdsByPhone(any(), any(), any());
    }

    @Test
    void ordinaryPhoneLooksUpOnlyAccountsWithdrawnWithinThePolicyRetention() {
        // 처리방침의 보유 기간(탈퇴일로부터 2년)이 지난 번호는 수동 파기 전이라도 판정에 쓰지 않는다.
        LocalDateTime twoYearsAgo = LocalDateTime.ofInstant(NOW, SEOUL).minusYears(2);
        given(userReader.getActive(1L)).willReturn(user("010-2222-3333"));
        given(userRepository.findWithdrawnUserIdsByPhone("010-2222-3333", 1L, twoYearsAgo))
                .willReturn(List.of(7L, 3L));

        assertThat(adapter.findWithdrawnAccountsWithSamePhone(1L)).containsExactly(7L, 3L);
    }

    private static User user(String phone) {
        return User.builder()
                .email("owner@example.com")
                .phone(phone)
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
    }
}
