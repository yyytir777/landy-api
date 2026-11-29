package com.landy.core.rental.payment.implementation.calculation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.payment.application.calculation.OutstandingCalculation;
import com.landy.core.rental.payment.application.calculation.OutstandingInstallment;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentDraft;
import com.landy.core.rental.payment.application.calculation.PaymentRuleEngine;
import com.landy.core.rental.payment.application.calculation.PaymentRuleViolation;
import com.landy.core.rental.payment.application.calculation.PaymentRuleViolationException;
import com.landy.core.rental.payment.application.calculation.RecordedPaymentSnapshot;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy.Allocation;
import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 임대 대상의 저장 위치와 무관하게 납부 생성·완납·미정산을 계산한다. */
@Component
@RequiredArgsConstructor
public class DefaultPaymentRuleEngine implements PaymentRuleEngine {

    private final PaymentAllocationPolicy paymentAllocationPolicy;

    /** 계약 기간·귀속월 청구·납부일·중복을 검증하고 배분된 납부 초안을 계산한다. 저장소 접근 없이 전달받은 스냅샷만 사용한다. */
    @Override
    public PaymentDraft createDraft(
            PaymentAccountSnapshot account,
            YearMonth billingMonth,
            LocalDate paidAt,
            long amount,
            Long requestedRentAmount,
            Long requestedMaintenanceAmount,
            PaymentSource source,
            LocalDate today) {
        if (paidAt == null || paidAt.isAfter(today)) {
            throw BusinessException.of(ErrorCode.PAYMENT_PAID_AT_IN_FUTURE);
        }
        if (account.payments().containsKey(billingMonth)) {
            throw BusinessException.of(ErrorCode.PAYMENT_DUPLICATED);
        }
        BillingTerms terms = terms(account, billingMonth);
        List<ChargeLine> chargeLines = BillingRule.billableChargeLines(account.contract(), terms, billingMonth);
        if (chargeLines.isEmpty()) {
            LocalDate billingReferenceDate = BillingRule.calculateBillingReferenceDate(terms, billingMonth);
            if (account.contract().contains(billingReferenceDate)) {
                throw BusinessException.of(ErrorCode.PAYMENT_NOT_BILLABLE);
            }
            throw new PaymentRuleViolationException(PaymentRuleViolation.BILLING_MONTH_OUTSIDE_CONTRACT);
        }
        Allocation allocation =
                paymentAllocationPolicy.resolve(amount, requestedRentAmount, requestedMaintenanceAmount, chargeLines);
        return new PaymentDraft(
                null, billingMonth, paidAt, amount, allocation.rentAmount(), allocation.maintenanceAmount(), source);
    }

    /** 등록 전 납부일이 지난 회차를 당시 임대료·관리비 합계로 초기화하며, 청구가 없는 회차는 남기지 않는다. */
    @Override
    public List<PaymentDraft> initialHistory(PaymentAccountSnapshot account, LocalDate today, int maxMonths) {
        if (maxMonths <= 0) {
            return List.of();
        }
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth firstMonth = laterOf(account.contract().anchorMonth(), currentMonth.minusMonths(maxMonths - 1L));
        List<PaymentDraft> drafts = new ArrayList<>();
        for (YearMonth month = firstMonth; !month.isAfter(currentMonth); month = month.plusMonths(1)) {
            if (account.payments().containsKey(month)) {
                continue;
            }
            BillingTerms terms = terms(account, month);
            LocalDate dueDate = BillingRule.calculateDueDate(account.contract(), terms, month);
            List<ChargeLine> chargeLines = BillingRule.billableChargeLines(account.contract(), terms, month);
            if (!dueDate.isBefore(today) || chargeLines.isEmpty()) {
                continue;
            }
            long amount = total(chargeLines, null);
            if (amount == 0L) {
                continue;
            }
            Allocation allocation = paymentAllocationPolicy.allocate(amount, chargeLines);
            drafts.add(new PaymentDraft(
                    null,
                    month,
                    dueDate,
                    amount,
                    allocation.rentAmount(),
                    allocation.maintenanceAmount(),
                    PaymentSource.INITIALIZED));
        }
        return List.copyOf(drafts);
    }

    /** 납부일이 도래한 미완납 회차를 완납 상태로 만들 초안을 계산한다. 기존 부분 납부는 갱신 대상으로 표시하고 완납·무청구 회차는 제외한다. */
    @Override
    public List<PaymentDraft> settle(PaymentAccountSnapshot account, LocalDate paidAt) {
        YearMonth lastMonth = account.contract().endDate() == null
                ? YearMonth.from(paidAt)
                : earlierOf(YearMonth.from(account.contract().endDate()), YearMonth.from(paidAt));
        List<PaymentDraft> drafts = new ArrayList<>();
        for (YearMonth month = account.contract().anchorMonth();
                !month.isAfter(lastMonth);
                month = month.plusMonths(1)) {
            BillingTerms terms = terms(account, month);
            LocalDate dueDate = BillingRule.calculateDueDate(account.contract(), terms, month);
            List<ChargeLine> chargeLines = BillingRule.billableChargeLines(account.contract(), terms, month);
            if (dueDate.isAfter(paidAt) || chargeLines.isEmpty()) {
                continue;
            }
            long amount = total(chargeLines, null);
            RecordedPaymentSnapshot existing = account.payments().get(month);
            if (existing != null && existing.amount() >= amount) {
                continue;
            }
            Allocation allocation = paymentAllocationPolicy.allocate(amount, chargeLines);
            drafts.add(new PaymentDraft(
                    existing == null ? null : existing.storedPaymentId(),
                    month,
                    paidAt,
                    amount,
                    allocation.rentAmount(),
                    allocation.maintenanceAmount(),
                    PaymentSource.MANUAL));
        }
        return List.copyOf(drafts);
    }

    /** 기준일보다 납부 예정일이 앞서고 잔액이 있는 회차를 오래된 월부터 계산해 미납 조회와 알림이 같은 판단을 사용하게 한다. */
    @Override
    public OutstandingCalculation calculateOutstanding(
            PaymentAccountSnapshot account, LocalDate asOfDate, YearMonth lastBillingMonth) {
        return calculateOutstanding(account, asOfDate, lastBillingMonth, false);
    }

    /** 수납 토글은 납부일 당일에도 처리할 수 있으므로 장기 회차와 함께 보여줄 당일 잔액까지 계산한다. */
    @Override
    public OutstandingCalculation calculateCollectible(
            PaymentAccountSnapshot account, LocalDate asOfDate, YearMonth lastBillingMonth) {
        return calculateOutstanding(account, asOfDate, lastBillingMonth, true);
    }

    /** 미납 알림은 당일 회차를 제외하고 수납 화면은 포함하도록 탐색 경계만 구분한다. 금액·주기 판정은 동일하다. */
    private OutstandingCalculation calculateOutstanding(
            PaymentAccountSnapshot account, LocalDate asOfDate, YearMonth lastBillingMonth, boolean includeDueToday) {
        YearMonth effectiveLastMonth = earlierOf(lastBillingMonth, YearMonth.from(asOfDate));
        if (effectiveLastMonth.isBefore(account.contract().anchorMonth())) {
            return new OutstandingCalculation(List.of());
        }
        List<OutstandingInstallment> installments = new ArrayList<>();
        for (YearMonth month = account.contract().anchorMonth();
                !month.isAfter(effectiveLastMonth);
                month = month.plusMonths(1)) {
            RecordedPaymentSnapshot payment = account.payments().get(month);
            BillingSettlement settlement = BillingSettlement.of(
                    account.contract(), account.policies(), month, payment == null ? 0L : payment.amount(), asOfDate);
            // 예정일이 판정일 이후인 회차는 미래 청구이므로 잔액이 있어도 미정산에 넣지 않는다.
            if (settlement.dueDate().isAfter(asOfDate)
                    || (!includeDueToday && settlement.dueDate().equals(asOfDate))
                    || settlement.remainingAmount() == 0L) {
                continue;
            }
            installments.add(new OutstandingInstallment(
                    month,
                    settlement.dueDate(),
                    settlement.status(),
                    settlement.rentAmount(),
                    settlement.maintenanceAmount(),
                    settlement.totalCharge(),
                    settlement.paidAmount(),
                    settlement.remainingAmount()));
        }
        return new OutstandingCalculation(installments);
    }

    /** 귀속월의 유효 청구 조건을 선택하고 그보다 이른 이력이 없으면 가장 오래된 조건으로 계산을 이어간다. */
    private BillingTerms terms(PaymentAccountSnapshot account, YearMonth month) {
        return BillingPolicyTimeline.findEffective(account.policies(), month)
                .orElseGet(() -> account.policies().stream()
                        .min(Comparator.comparing(
                                com.landy.core.rental.billing.domain.EffectiveBillingTerms::effectiveFromMonth))
                        .orElseThrow(() -> new IllegalStateException("청구 정책이 없습니다."))
                        .terms());
    }

    /** 청구 라인에서 지정 항목 또는 전체 금액을 합산해 정산 초안에 사용할 청구액을 구한다. */
    private long total(List<ChargeLine> chargeLines, ChargeType type) {
        return chargeLines.stream()
                .filter(line -> type == null || line.chargeType() == type)
                .mapToLong(ChargeLine::amount)
                .sum();
    }

    /** 요청한 계산 범위가 계약 종료월이나 기준월을 넘지 않도록 두 월 중 이른 값을 선택한다. */
    private YearMonth earlierOf(YearMonth first, YearMonth second) {
        return first.isBefore(second) ? first : second;
    }

    /** 과거 납부 이력 생성 범위가 계약 시작월이나 최대 보관 범위보다 앞서지 않도록 늦은 월을 선택한다. */
    private YearMonth laterOf(YearMonth first, YearMonth second) {
        return first.isAfter(second) ? first : second;
    }
}
