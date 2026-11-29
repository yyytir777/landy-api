package com.landy.batch.notification.implementation.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.RecordedPaymentSnapshot;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;

class BillingNotificationPolicyTest {

    private final BillingNotificationPolicy policy =
            new BillingNotificationPolicy(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()));

    @Test
    void tenantAndParkingUseSameDueDecision() {
        LocalDate today = LocalDate.of(2026, 9, 5);

        assertThat(policy.decide(context(account(null), "대상", "임대료"), today))
                .extracting(BillingNotificationDecision::type)
                .containsExactly(NotificationType.DUE);
        assertThat(policy.decide(context(account(null), "대상", "주차비"), today))
                .extracting(BillingNotificationDecision::type)
                .containsExactly(NotificationType.DUE);
    }

    @Test
    void createsDailyOverdueForOldestOutstandingAndSkipsPaidAccount() {
        LocalDate today = LocalDate.of(2026, 9, 7);
        List<BillingNotificationDecision> overdue = policy.decide(context(account(null), "101호 홍길동님", "임대료"), today);

        assertThat(overdue).singleElement().satisfies(decision -> {
            assertThat(decision.type()).isEqualTo(NotificationType.OVERDUE);
            assertThat(decision.targetDate()).isEqualTo(LocalDate.of(2026, 9, 5));
            assertThat(decision.daysAfterDueDate()).isEqualTo(2);
            assertThat(decision.content()).isEqualTo("101호 홍길동님의 임대료가 2일째 미납이에요.");
        });
        assertThat(policy.decide(context(account(110_000L), "101호 홍길동님", "임대료"), today))
                .isEmpty();
    }

    @Test
    void honorsContractAndUserSwitchesAndCreatesExpiryDecision() {
        PaymentAccountSnapshot endingAccount = new PaymentAccountSnapshot(
                new BillingContractPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 5)),
                account(null).policies(),
                Map.of());
        BillingNotificationContext expiryOnly = new BillingNotificationContext(
                endingAccount, "A-01 주차면 김주차님", "주차비", true, false, false, true, false, ContractType.ROOM);

        assertThat(policy.decide(expiryOnly, LocalDate.of(2026, 9, 5)))
                .singleElement()
                .satisfies(decision -> assertThat(decision.type()).isEqualTo(NotificationType.CONTRACT_EXPIRING));
        assertThat(policy.decide(
                        new BillingNotificationContext(
                                endingAccount, "대상", "주차비", false, true, true, true, false, ContractType.ROOM),
                        LocalDate.of(2026, 9, 5)))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"2026-11-07, 2026-11-04", "2027-01-01, 2026-12-29", "2028-03-03, 2028-02-29"})
    void contractStartIsExactlyThreeCalendarDaysBeforeTheStartWithoutBillingData(LocalDate start, LocalDate today) {
        PaymentAccountSnapshot future =
                new PaymentAccountSnapshot(new BillingContractPeriod(start, null), List.of(), Map.of());
        BillingNotificationContext enabled = new BillingNotificationContext(
                future, "101호 홍길동님", "임대료", true, false, false, false, true, ContractType.ROOM);

        assertThat(policy.decide(enabled, today)).singleElement().satisfies(decision -> {
            assertThat(decision.type()).isEqualTo(NotificationType.CONTRACT_STARTING);
            assertThat(decision.targetDate()).isEqualTo(start);
            assertThat(decision.daysAfterDueDate()).isNull();
        });
        for (LocalDate otherDay : List.of(today.minusDays(1), today.plusDays(1), start)) {
            assertThat(policy.decide(enabled, otherDay)).isEmpty();
        }
        assertThat(policy.decide(
                        new BillingNotificationContext(
                                future, "대상", "임대료", false, false, false, false, true, ContractType.ROOM),
                        today))
                .isEmpty();
        assertThat(policy.decide(
                        new BillingNotificationContext(
                                future, "대상", "임대료", true, false, false, false, false, ContractType.ROOM),
                        today))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "ROOM, 입주 예정 알림, 입주",
        "COMMERCIAL, 계약 시작 알림, 계약 시작",
        "PARKING, 주차 이용 시작 알림, 이용 시작",
        "OTHERS, 계약 시작 알림, 계약 시작"
    })
    void contractStartUsesTheContractTypesLanguage(ContractType type, String title, String milestone) {
        LocalDate today = LocalDate.of(2026, 11, 4);
        PaymentAccountSnapshot future =
                new PaymentAccountSnapshot(new BillingContractPeriod(today.plusDays(3), null), List.of(), Map.of());

        assertThat(policy.decide(
                        new BillingNotificationContext(future, "대상님", "임대료", true, false, false, false, true, type),
                        today))
                .singleElement()
                .satisfies(decision -> {
                    assertThat(decision.title()).isEqualTo(title);
                    assertThat(decision.content()).isEqualTo("대상님의 " + milestone + "까지 3일 남았어요.");
                });
    }

    private BillingNotificationContext context(PaymentAccountSnapshot account, String label, String chargeLabel) {
        return new BillingNotificationContext(
                account, label, chargeLabel, true, true, true, false, false, ContractType.ROOM);
    }

    private PaymentAccountSnapshot account(Long paidAmount) {
        YearMonth month = YearMonth.of(2026, 9);
        Map<YearMonth, RecordedPaymentSnapshot> payments = paidAmount == null
                ? Map.of()
                : Map.of(month, new RecordedPaymentSnapshot(1L, month, paidAmount, paidAmount - 10_000L, 10_000L));
        return new PaymentAccountSnapshot(
                new BillingContractPeriod(LocalDate.of(2026, 9, 1), null),
                List.of(new EffectiveBillingTerms(
                        1L,
                        LocalDate.of(2026, 9, 1),
                        new BillingTerms(100_000L, 10_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY))),
                payments);
    }
}
