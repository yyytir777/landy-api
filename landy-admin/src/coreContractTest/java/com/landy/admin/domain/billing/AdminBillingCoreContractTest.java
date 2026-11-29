package com.landy.admin.domain.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.domain.vo.AdminMoney;
import com.landy.admin.global.exception.AdminException;
import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentDraft;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.usecases.global.exception.BusinessException;

/**
 * 관리자 계약서 등록이 만드는 초기 납부 이력과 그 계산에 쓰는 청구 규칙이 사용자 경로(core)와 같은 결과를 내는지 대조한다.
 *
 * <p>관리자는 청구 계산 로직을 복제해 소유하므로 결과가 어긋나면 관리자가 등록한 계약의 납부 원장이 사용자 앱 계산과 영구히 달라진다.
 * 계약 유형(호실·상가·주차·기타)은 청구 계산 입력이 아니므로 계약 조건 축으로 대조하고, 유형별 등록 흐름은 PostgreSQL 쓰기 대조
 * 테스트가 확인한다. 격자 대조는 기준일·계약 시작월·시작일·납부일·주기·청구 시점·종료일을 모두 조합하고, 표본 대조는 정책 변경
 * 이력·금액·보관 개월 수까지 섞은 고정 시드 시나리오를 돌린다.
 */
class AdminBillingCoreContractTest {

    private static final DefaultPaymentRuleEngine CORE_ENGINE =
            new DefaultPaymentRuleEngine(new PaymentAllocationPolicy());

    private static final List<LocalDate> TODAYS = List.of(
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 1),
            LocalDate.of(2025, 1, 31),
            LocalDate.of(2025, 12, 31),
            LocalDate.of(2026, 9, 16),
            LocalDate.of(2028, 2, 28));
    private static final List<Integer> START_MONTH_OFFSETS =
            List.of(-150, -121, -120, -119, -25, -13, -12, -1, 0, 1, 3);
    private static final List<Integer> DAYS = List.of(1, 15, 28, 29, 30, 31);
    private static final List<CycleTiming> CYCLE_TIMINGS = List.of(
            new CycleTiming(AdminRentChargeFrequency.MONTHLY, AdminBillingTiming.PREPAID),
            new CycleTiming(AdminRentChargeFrequency.MONTHLY, AdminBillingTiming.POSTPAID),
            new CycleTiming(AdminRentChargeFrequency.ONE_TIME, AdminBillingTiming.PREPAID),
            // 등록 검증과 DB CHECK가 막는 조합이다. 계산이 같은 예외로 실패하는지도 대조한다.
            new CycleTiming(AdminRentChargeFrequency.ONE_TIME, AdminBillingTiming.POSTPAID));

    @Test
    void initialHistoryMatchesCoreAcrossTheContractGrid() {
        int scenarios = 0;
        int withDrafts = 0;
        for (LocalDate today : TODAYS) {
            for (int offset : START_MONTH_OFFSETS) {
                for (int startDay : DAYS) {
                    LocalDate start = atDay(YearMonth.from(today).plusMonths(offset), startDay);
                    for (LocalDate end : endVariants(start, today)) {
                        for (CycleTiming cycleTiming : CYCLE_TIMINGS) {
                            for (int paymentDay : DAYS) {
                                AdminBillingTerms terms = new AdminBillingTerms(
                                        6_000_000L, 70_000L, paymentDay, cycleTiming.timing(), cycleTiming.cycle());
                                List<AdminEffectiveBillingTerms> policies = registrationPolicies(start, terms, 11L);
                                Object admin = outcome(() -> admin(start, end, policies, today, 120));
                                scenarios++;
                                assertThat(admin)
                                        .as(
                                                "today=%s start=%s end=%s %s day=%d",
                                                today, start, end, cycleTiming, paymentDay)
                                        .isEqualTo(outcome(() -> core(start, end, policies, today, 120)));
                                if (admin instanceof List<?> drafts && !drafts.isEmpty()) {
                                    withDrafts++;
                                }
                            }
                        }
                    }
                }
            }
        }
        // 격자가 실제로 지난 회차를 만드는 경우를 충분히 덮는지 확인한다(빈 결과끼리만 같은 비교를 막는다).
        assertThat(scenarios).isGreaterThan(30_000);
        assertThat(withDrafts).isGreaterThan(scenarios / 3);
    }

    @Test
    void initialHistoryMatchesCoreForSampledPolicyHistoriesAmountsAndLimits() {
        Random random = new Random(20261001L);
        int scenarios = 0;
        int withPolicyChanges = 0;
        for (int index = 0; index < 20_000; index++) {
            LocalDate today = pick(random, TODAYS).plusDays(random.nextInt(-40, 41));
            LocalDate start = today.plusDays(random.nextInt(-130 * 31, 4 * 31));
            LocalDate end = random.nextInt(3) == 0 ? null : start.plusDays(random.nextInt(0, 3 * 366));
            CycleTiming cycleTiming = pick(random, CYCLE_TIMINGS.subList(0, 3));
            long[] amounts = pick(
                    random,
                    List.of(
                            new long[] {500_000L, 0L},
                            new long[] {0L, 50_000L},
                            new long[] {500_000L, 50_000L},
                            new long[] {0L, 0L},
                            new long[] {AdminMoney.MAX_WON, 0L},
                            new long[] {AdminMoney.MAX_WON - 1L, 1L},
                            new long[] {6_000_000L, 70_000L}));
            int paymentDay = random.nextInt(1, 32);
            AdminBillingTerms base = new AdminBillingTerms(
                    amounts[0], amounts[1], paymentDay, cycleTiming.timing(), cycleTiming.cycle());
            List<AdminEffectiveBillingTerms> policies =
                    new ArrayList<>(registrationPolicies(start, base, random.nextLong(1, 1_000)));
            int changes = random.nextInt(0, 4);
            for (int change = 0; change < changes; change++) {
                // 시작월 이전·같은 달·이후·오늘 뒤의 예약 변경과 같은 적용월 중복을 모두 섞는다.
                LocalDate month =
                        YearMonth.from(start).plusMonths(random.nextInt(-3, 40)).atDay(1);
                policies.add(new AdminEffectiveBillingTerms(
                        random.nextLong(1, 1_000),
                        month,
                        new AdminBillingTerms(
                                random.nextLong(0, 3_000_000),
                                random.nextBoolean() ? 0L : random.nextLong(0, 200_000),
                                random.nextInt(1, 32),
                                cycleTiming.timing(),
                                cycleTiming.cycle())));
                withPolicyChanges++;
            }
            int maxMonths = pick(random, List.of(120, 120, 120, 12, 1, 0, -1));
            Object admin = outcome(() -> admin(start, end, policies, today, maxMonths));
            scenarios++;
            assertThat(admin)
                    .as(
                            "#%d today=%s start=%s end=%s policies=%s max=%d",
                            index, today, start, end, policies, maxMonths)
                    .isEqualTo(outcome(() -> core(start, end, policies, today, maxMonths)));
        }
        assertThat(scenarios).isEqualTo(20_000);
        assertThat(withPolicyChanges).isGreaterThan(10_000);
    }

    @Test
    void storedPolicyWithoutEarlierHistoryFallsBackToTheOldestPolicyLikeCore() {
        LocalDate start = LocalDate.of(2026, 1, 10);
        List<AdminEffectiveBillingTerms> policies = List.of(new AdminEffectiveBillingTerms(
                7L,
                LocalDate.of(2026, 4, 1),
                new AdminBillingTerms(400_000L, 0L, 5, AdminBillingTiming.PREPAID, AdminRentChargeFrequency.MONTHLY)));

        Object admin = outcome(() -> admin(start, null, policies, LocalDate.of(2026, 6, 20), 120));

        assertThat(admin).isEqualTo(outcome(() -> core(start, null, policies, LocalDate.of(2026, 6, 20), 120)));
        assertThat((List<?>) admin).hasSize(5);
        assertThat(outcome(() -> admin(start, null, List.of(), LocalDate.of(2026, 6, 20), 120)))
                .isEqualTo(outcome(() -> core(start, null, List.of(), LocalDate.of(2026, 6, 20), 120)));
    }

    @Test
    void chargeLinesDueDatesAndReferenceDatesMatchCoreMonthByMonth() {
        for (CycleTiming cycleTiming : CYCLE_TIMINGS.subList(0, 3)) {
            for (int startDay : DAYS) {
                LocalDate start = atDay(YearMonth.of(2023, 11), startDay);
                for (LocalDate end : endVariants(start, LocalDate.of(2025, 2, 10))) {
                    for (int paymentDay : DAYS) {
                        AdminBillingTerms terms = new AdminBillingTerms(
                                1_200_000L, 30_000L, paymentDay, cycleTiming.timing(), cycleTiming.cycle());
                        AdminBillingContractPeriod adminContract = new AdminBillingContractPeriod(start, end);
                        BillingContractPeriod coreContract = new BillingContractPeriod(start, end);
                        BillingTerms coreTerms = coreTerms(terms);
                        for (int month = -2; month < 40; month++) {
                            YearMonth billingMonth = YearMonth.from(start).plusMonths(month);
                            String scenario = "%s start=%s end=%s day=%d month=%s"
                                    .formatted(cycleTiming, start, end, paymentDay, billingMonth);
                            assertThat(lines(AdminBillingRule.billableChargeLines(adminContract, terms, billingMonth)))
                                    .as(scenario)
                                    .isEqualTo(coreLines(
                                            BillingRule.billableChargeLines(coreContract, coreTerms, billingMonth)));
                            assertThat(AdminBillingRule.calculateDueDate(adminContract, terms, billingMonth))
                                    .as(scenario)
                                    .isEqualTo(BillingRule.calculateDueDate(coreContract, coreTerms, billingMonth));
                            assertThat(AdminBillingRule.calculateBillingReferenceDate(terms, billingMonth))
                                    .as(scenario)
                                    .isEqualTo(BillingRule.calculateBillingReferenceDate(coreTerms, billingMonth));
                            assertThat(adminContract.contains(billingMonth.atDay(1)))
                                    .isEqualTo(coreContract.contains(billingMonth.atDay(1)));
                        }
                    }
                }
            }
        }
    }

    @Test
    void amountValidationAndMoneyRangeMatchCore() {
        List<Long> values = List.of(
                Long.MIN_VALUE,
                -1L,
                0L,
                1L,
                AdminMoney.MAX_WON - 1L,
                AdminMoney.MAX_WON,
                AdminMoney.MAX_WON + 1L,
                Long.MAX_VALUE);
        assertThat(AdminMoney.MAX_WON).isEqualTo(Money.MAX_WON);
        for (Long rent : withNull(values)) {
            for (Long maintenance : withNull(values)) {
                assertThat(outcome(() -> {
                            AdminBillingTerms.validateAmounts(rent, maintenance);
                            return "valid";
                        }))
                        .as("rent=%s maintenance=%s", rent, maintenance)
                        .isEqualTo(outcome(() -> {
                            BillingTerms.validateAmounts(rent, maintenance);
                            return "valid";
                        }));
            }
            if (rent != null) {
                assertThat(outcome(() -> new AdminMoney(rent).won())).isEqualTo(outcome(() -> new Money(rent).won()));
            }
        }
    }

    private static List<Long> withNull(List<Long> values) {
        List<Long> withNull = new ArrayList<>(values);
        withNull.add(null);
        return withNull;
    }

    /** 사용자 등록과 같이 계약 기본 조건(정책 ID 없음)과 같은 달에 저장된 최초 정책을 둔다. */
    private static List<AdminEffectiveBillingTerms> registrationPolicies(
            LocalDate start, AdminBillingTerms terms, long storedPolicyId) {
        LocalDate startMonth = start.withDayOfMonth(1);
        return List.of(
                new AdminEffectiveBillingTerms(null, startMonth, terms),
                new AdminEffectiveBillingTerms(storedPolicyId, startMonth, terms));
    }

    private static List<LocalDate> endVariants(LocalDate start, LocalDate today) {
        List<LocalDate> ends = new ArrayList<>();
        ends.add(null);
        for (LocalDate candidate : List.of(
                start,
                start.plusMonths(1).minusDays(1),
                start.plusMonths(11),
                start.plusYears(1).minusDays(1),
                start.plusYears(2).plusDays(15),
                today.minusDays(1),
                today,
                today.plusDays(1))) {
            if (!candidate.isBefore(start) && !ends.contains(candidate)) {
                ends.add(candidate);
            }
        }
        return ends;
    }

    private static List<Map<String, Object>> admin(
            LocalDate start, LocalDate end, List<AdminEffectiveBillingTerms> policies, LocalDate today, int max) {
        return AdminInitialPaymentHistory.calculate(new AdminBillingContractPeriod(start, end), policies, today, max)
                .stream()
                .map(draft -> draft(
                        draft.billingMonth(),
                        draft.paidAt(),
                        draft.amount(),
                        draft.rentAmount(),
                        draft.maintenanceAmount(),
                        draft.paymentSource().name()))
                .toList();
    }

    private static List<Map<String, Object>> core(
            LocalDate start, LocalDate end, List<AdminEffectiveBillingTerms> policies, LocalDate today, int max) {
        PaymentAccountSnapshot account = new PaymentAccountSnapshot(
                new BillingContractPeriod(start, end),
                policies.stream()
                        .map(policy -> new EffectiveBillingTerms(
                                policy.policyId(), policy.effectiveFromMonth(), coreTerms(policy.terms())))
                        .toList(),
                Map.of());
        List<PaymentDraft> drafts = CORE_ENGINE.initialHistory(account, today, max);
        assertThat(drafts)
                .allSatisfy(draft -> assertThat(draft.storedPaymentId()).isNull());
        return drafts.stream()
                .map(draft -> draft(
                        draft.billingMonth(),
                        draft.paidAt(),
                        draft.amount(),
                        draft.rentAmount(),
                        draft.maintenanceAmount(),
                        draft.paymentSource().name()))
                .toList();
    }

    private static Map<String, Object> draft(
            YearMonth month, LocalDate paidAt, long amount, long rent, long maintenance, String source) {
        return Map.of(
                "billingMonth", month,
                "paidAt", paidAt,
                "amount", amount,
                "rentAmount", rent,
                "maintenanceAmount", maintenance,
                "paymentSource", source);
    }

    private static BillingTerms coreTerms(AdminBillingTerms terms) {
        return new BillingTerms(
                terms.rentPrice(),
                terms.maintenanceFee(),
                terms.paymentDay(),
                BillingTiming.valueOf(terms.billingTiming().name()),
                BillingCycle.valueOf(terms.rentChargeFrequency().name()));
    }

    private static List<String> lines(List<AdminChargeLine> lines) {
        return lines.stream()
                .map(line -> line.chargeType().name() + ":" + line.amount())
                .toList();
    }

    private static List<String> coreLines(List<com.landy.core.rental.tenant.domain.type.ChargeLine> lines) {
        return lines.stream()
                .map(line -> line.chargeType().name() + ":" + line.amount())
                .toList();
    }

    /** 계산 결과, 또는 같은 입력에서 던진 예외를 오류 코드 이름·예외 종류로 비교할 수 있게 만든다. */
    private static Object outcome(Supplier<?> calculation) {
        try {
            return calculation.get();
        } catch (AdminException exception) {
            return "business:" + exception.getErrorCode().name();
        } catch (BusinessException exception) {
            return "business:" + exception.getErrorCode().name();
        } catch (RuntimeException exception) {
            return exception.getClass().getName() + ":" + exception.getMessage();
        }
    }

    private static LocalDate atDay(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }

    private static <T> T pick(Random random, List<T> values) {
        return values.get(random.nextInt(values.size()));
    }

    private record CycleTiming(AdminRentChargeFrequency cycle, AdminBillingTiming timing) {

        @Override
        public String toString() {
            return cycle + "/" + timing;
        }
    }
}
