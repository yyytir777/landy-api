package com.landy.core.usage.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.landy.core.usage.domain.entity.UsageAllowance;
import com.landy.core.usage.domain.entity.UsageReservation;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.domain.type.UsageReservationStatus;

class UsageAllowanceTest {

    @Test
    void newAccountHasNoFreeAlimtalkAndFiveOneTimeContracts() {
        UsageAllowance allowance = UsageAllowance.initial(1L);
        assertThat(allowance.getAlimtalkRemaining()).isZero();
        assertThat(allowance.getAlimtalkFreeLimit()).isZero();
        assertThat(allowance.reserve(UsageFeature.ALIMTALK)).isFalse();
        assertThat(allowance.getContractRemaining()).isEqualTo(5);
        consumeContracts(allowance, 5);
        assertThat(allowance.reserve(UsageFeature.CONTRACT_REGISTRATION)).isFalse();
    }

    @Test
    void rejoiningKeepsUsedContractBalanceInsteadOfGrantingFiveAgain() {
        UsageAllowance original = UsageAllowance.initial(1L);
        consumeContracts(original, 4);
        UsageAllowance rejoined = UsageAllowance.continuing(2L, original);
        assertThat(rejoined.getContractRemaining()).isEqualTo(1);
        assertThat(rejoined.getAlimtalkFreeLimit()).isZero();
    }

    @Test
    void rejectedReservationsReturnOnlyTheReservedCredits() {
        UsageAllowance allowance = UsageAllowance.initial(1L);
        consumeContracts(allowance, 3);
        allowance.reserve(UsageFeature.CONTRACT_REGISTRATION);
        allowance.settle(UsageFeature.CONTRACT_REGISTRATION, false);
        assertThat(allowance.getContractRemaining()).isEqualTo(2);
        assertThat(allowance.getContractReserved()).isZero();
    }

    @Test
    void insufficientReservationAndInvalidSettlementNeverMakeBalanceNegative() {
        UsageAllowance allowance = UsageAllowance.initial(1L);
        consumeContracts(allowance, 5);
        assertThat(allowance.reserve(UsageFeature.CONTRACT_REGISTRATION)).isFalse();
        assertThatThrownBy(() -> allowance.settle(UsageFeature.CONTRACT_REGISTRATION, false))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void firstSettlementWinsEvenWhenLateProviderReplyDisagrees() {
        UsageReservation reservation = UsageReservation.reserve(1L, UsageFeature.ALIMTALK, "send-1", false);
        assertThat(reservation.settle(false, Instant.EPOCH)).isTrue();
        assertThat(reservation.settle(true, Instant.EPOCH.plusSeconds(30))).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(UsageReservationStatus.RELEASED);
    }

    private void consumeContracts(UsageAllowance allowance, int count) {
        for (int index = 0; index < count; index++) {
            assertThat(allowance.reserve(UsageFeature.CONTRACT_REGISTRATION)).isTrue();
            allowance.settle(UsageFeature.CONTRACT_REGISTRATION, true);
        }
    }
}
